package app.dual.dual_license_server.auth;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.auth.dto.request.ConsoleTotpRequest;
import app.dual.dual_license_server.auth.dto.request.EmailVerifyRequest;
import app.dual.dual_license_server.auth.dto.request.IdTokenRequest;
import app.dual.dual_license_server.auth.dto.request.SocialSignUpRequest;
import app.dual.dual_license_server.auth.dto.response.SignInResponse;
import app.dual.dual_license_server.business.MembershipService;
import app.dual.dual_license_server.common.Hashes;
import app.dual.dual_license_server.common.exception.ApiException;
import app.dual.dual_license_server.common.exception.ErrorCode;
import app.dual.dual_license_server.common.ratelimit.RateLimiter;
import app.dual.dual_license_server.device.Device.Platform;
import app.dual.dual_license_server.device.DeviceInfo;
import app.dual.dual_license_server.user.Identity.Provider;
import app.dual.dual_license_server.user.SignInIdentity;
import app.dual.dual_license_server.user.User;
import app.dual.dual_license_server.user.UserService;

/**
 * Sign-in and sign-up by email code, Google and Apple. Each verified identity is matched to a
 * user according to the intent: {@code SIGN_IN} only finds (or links by verified email) an
 * existing user, {@code SIGN_UP} only creates one. The session itself is {@link SessionService}.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuthService {

	static final Duration SIGN_UP_TOKEN_TTL = Duration.ofMinutes(10);

	private final EmailCodeService emailCodes;

	private final SocialTokenVerifier socialTokens;

	private final UserService users;

	private final SessionService sessions;

	private final MembershipService memberships;

	private final SignUpTokenRepository signUpTokens;

	private final RateLimiter rateLimiter;

	private final ConsoleTwoStepService consoleTwoStep;

	private final AppleTokenService appleTokens;

	private final ReactiveMongoTemplate mongo;

	private final Clock clock;

	/**
	 * {@code POST /v1/auth/email/verify}: checks the code, then signs in the user. A code requested
	 * with {@code SIGN_UP} creates the user if needed (linking if one appeared meanwhile); a
	 * {@code SIGN_IN} code never creates one (404 {@code /problems/account-not-found}). A
	 * matching {@code SIGN_UP} code needs {@code displayName}; it is checked before the code is
	 * used, so a missing name is 400 and the code still works (a wrong code is still 401). An invited
	 * Owner may leave it out: the name given at onboarding is used.
	 * {@code client: CONSOLE} signs an Owner, Admin or Billing member in on a WEB device; a
	 * {@code SIGN_UP} code there joins with a console-granting invite (its {@code inviteToken} is
	 * required, see {@link MembershipService#consoleJoinCheck}) exactly like the app sign-up.
	 */
	public Mono<SignInResponse> signInWithEmail(EmailVerifyRequest request, String clientIp) {
		log.info("Email sign-in attempt: client={}", request.client());
		boolean console = request.client() == SignInClient.CONSOLE;
		Mono<Void> appDevice = console ? Mono.empty() : Mono.fromRunnable(() -> requireAppDevice(request.device()));
		return limit(SignInBudget.CODE_CHECK, clientIp).then(appDevice)
			.then(givenName(request.displayName(), EmailCodeService.normalize(request.email())))
			.flatMap(name -> signInWithEmail(request, name, console, clientIp));
	}

	private Mono<SignInResponse> signInWithEmail(EmailVerifyRequest request, String name, boolean console, String clientIp) {
		Consumer<SignInIntent> beforeUse = intent -> {
			if (intent == SignInIntent.SIGN_UP) {
				UserService.requireDisplayName(name);
				if (console && (request.inviteToken() == null || request.inviteToken().isBlank())) {
					throw new ApiException(ErrorCode.BAD_REQUEST, "Invalid request content.").with("errors",
							List.of(Map.of("field", "inviteToken", "message", "is required to join from the console")));
				}
			}
		};
		return (console ? this.emailCodes.verify(request.email(), request.code(), beforeUse)
				: this.emailCodes.verifyApp(request.email(), request.code(), clientIp, beforeUse))
			.flatMap(verified -> {
				SignInIdentity identity = new SignInIdentity(Provider.EMAIL, verified.email(), verified.email(), true, null);
				if (console) {
					DeviceInfo d = request.device();
					DeviceInfo web = new DeviceInfo(d.installId(), Platform.WEB, d.model(), d.appVersion(), d.osVersion());
					if (verified.maySignUp()) {
						Mono<User> joined = this.memberships.consoleJoinCheck(verified.email(), request.inviteToken())
							.then(this.users.findAndLink(identity)
								.switchIfEmpty(Mono.defer(() -> this.users.create(identity,
										UserService.requireDisplayName(name), request.inviteToken()))));
						return consoleSession(joined, web, request.inviteToken());
					}
					return this.memberships.consoleCheck(verified.email())
						.then(consoleSession(this.users.findAndLink(identity), web, null));
				}
				Mono<User> user = this.users.findAndLink(identity)
					.switchIfEmpty(Mono.defer(() -> verified.maySignUp()
							? this.users.create(identity, UserService.requireDisplayName(name),
									request.inviteToken())
							: Mono.error(new ApiException(ErrorCode.ACCOUNT_NOT_FOUND))));
				return startSession(user, request.device(), request.inviteToken());
			});
	}

	/** {@code POST /v1/auth/oauth/google}. */
	public Mono<SignInResponse> signInWithGoogle(IdTokenRequest request, String clientIp) {
		log.info("Google sign-in attempt: intent={}", request.intent());
		return limit(SignInBudget.GOOGLE, clientIp).then(Mono.fromRunnable(() -> requireAppDevice(request.device())))
			.then(this.socialTokens.verifyGoogle(request.idToken()))
			.flatMap(identity -> social(identity, request.intent(), request.device(), request.displayName(),
					request.inviteToken(), null));
	}

	/** {@code POST /v1/auth/oauth/apple}. */
	public Mono<SignInResponse> signInWithApple(IdTokenRequest request, String clientIp) {
		log.info("Apple sign-in attempt: intent={}", request.intent());
		return limit(SignInBudget.APPLE, clientIp).then(Mono.fromRunnable(() -> requireAppDevice(request.device())))
			.then(this.socialTokens.verifyApple(request.idToken()))
			.flatMap(identity -> social(identity, request.intent(), request.device(), request.displayName(),
					request.inviteToken(), request.appleAuthorizationCode()));
	}

	/**
	 * {@code POST /v1/auth/oauth/sign-up}: creates the account offered by a social
	 * {@code SIGN_IN} 404, from its single-use {@code signUpToken}, and signs in. The name is
	 * checked before the token is used, so a 400 leaves it usable.
	 */
	public Mono<SignInResponse> signUpWithSocial(SocialSignUpRequest request, String clientIp) {
		log.info("Social sign-up completion attempt");
		Query live = Query.query(Criteria.where("_id").is(Hashes.sha256(request.signUpToken()))
			.and("expiresAt").gt(this.clock.instant()));
		return limit(SignInBudget.SOCIAL_SIGN_UP, clientIp).then(Mono.fromRunnable(() -> requireAppDevice(request.device())))
			.then(this.mongo.findOne(live, SignUpToken.class))
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.INVALID_SIGN_UP_TOKEN)))
			.flatMap(token -> displayName(request.displayName(), token.identity()))
			.then(this.mongo.findAndRemove(live, SignUpToken.class))
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.INVALID_SIGN_UP_TOKEN)))
			.flatMap(token -> startSession(signUp(token.identity(), request.displayName(), request.inviteToken())
				.delayUntil(_ -> this.appleTokens.saveAtSignIn(token.identity(), request.appleAuthorizationCode())),
					request.device(), request.inviteToken()));
	}

	/**
	 * {@code SIGN_IN}: the existing user (by identity, else linked by verified email), or 404
	 * {@code /problems/account-not-found} with a {@code signUpToken} when the token had a verified
	 * email. {@code SIGN_UP}: create, or 409 {@code /problems/account-exists}. {@code appleCode} is used
	 * only once the user is known, so after a 404 it still works for {@link #signUpWithSocial}.
	 */
	private Mono<SignInResponse> social(SignInIdentity identity, SignInIntent intent, DeviceInfo device,
			String requestedName, String inviteToken, String appleCode) {
		Mono<User> user = (intent == SignInIntent.SIGN_UP) ? signUp(identity, requestedName, inviteToken)
				: this.users.findAndLink(identity).switchIfEmpty(Mono.defer(() -> noAccount(identity)));
		return startSession(user.delayUntil(_ -> this.appleTokens.saveAtSignIn(identity, appleCode)), device, inviteToken);
	}

	/**
	 * Creates the user (joining a Business when the email has a pending invite), unless the
	 * identity or its verified email already has one (409); a re-invited removed member gets
	 * their existing account back. The name is as in {@link #displayName}.
	 */
	private Mono<User> signUp(SignInIdentity identity, String requestedName, String inviteToken) {
		Mono<Boolean> rejoin = (identity.verifiedEmail() == null) ? Mono.just(false)
				: this.memberships.canRejoin(identity.verifiedEmail());
		return this.users.exists(identity)
			.flatMap(exists -> !exists
					? displayName(requestedName, identity)
						.flatMap(name -> this.users.create(identity, name, inviteToken))
					: rejoin.flatMap(again -> again ? this.users.findAndLink(identity)
							: Mono.error(new ApiException(ErrorCode.ACCOUNT_EXISTS))));
	}

	/** The request's name, else the one on the email's pending Owner invite, else the provider's, else 400. */
	private Mono<String> displayName(String requested, SignInIdentity identity) {
		return givenName(requested, identity.verifiedEmail())
			.map(name -> UserService.requireDisplayName(name.isEmpty() ? identity.name() : name));
	}

	/** The request's name, else the one on the email's pending Owner invite, else "". */
	private Mono<String> givenName(String requested, String email) {
		if (requested != null && !requested.isBlank()) {
			return Mono.just(requested);
		}
		return (email == null) ? Mono.just("") : this.memberships.inviteeName(email).defaultIfEmpty("");
	}

	/**
	 * 404, writing no user; offers a sign-up token only if sign-up could succeed (verified email), and
	 * then names the Business (and the invited Owner) in {@code invite} when the email has a pending invite.
	 */
	private Mono<User> noAccount(SignInIdentity identity) {
		ApiException notFound = new ApiException(ErrorCode.ACCOUNT_NOT_FOUND);
		if (identity.verifiedEmail() == null) {
			return Mono.error(notFound);
		}
		String value = Hashes.randomToken();
		Instant expiresAt = this.clock.instant().plus(SIGN_UP_TOKEN_TTL);
		SignUpToken token = new SignUpToken(Hashes.sha256(value), identity.provider(), identity.subject(),
				identity.verifiedEmail(), identity.name(), expiresAt, identity.clientId());
		notFound.with("signUpToken", value).with("email", identity.verifiedEmail());
		if (identity.name() != null && !identity.name().isBlank()) {
			notFound.with("displayName", identity.name());
		}
		return this.signUpTokens.insert(token)
			.then(this.memberships.joinable(identity.verifiedEmail()))
			.doOnNext(join -> {
				String business = join.business().name();
				String name = join.invite().inviteeName();
				notFound.with("invite", (name == null) ? Map.of("businessName", business)
						: Map.of("businessName", business, "inviteeName", name));
			})
			.then(Mono.error(notFound));
	}

	/** A disabled user is refused, unless they are a removed Business member re-invited (re-activated here). */
	private Mono<SignInResponse> startSession(Mono<User> user, DeviceInfo device, String inviteToken) {
		return user.flatMap(found -> found.isActive() ? Mono.just(found) : this.memberships.rejoin(found, inviteToken))
			.flatMap(active -> this.sessions.signIn(active, device));
	}

	/** Console sign-in: with 2-step on, a pending token for {@link #completeConsoleTotp} instead of tokens. */
	private Mono<SignInResponse> consoleSession(Mono<User> user, DeviceInfo device, String inviteToken) {
		return user.flatMap(found -> Boolean.TRUE.equals(found.consoleTotpEnabled())
				? this.consoleTwoStep.start(found, device, inviteToken).map(SignInResponse::totpRequired)
				: startSession(Mono.just(found), device, inviteToken));
	}

	/** {@code POST /v1/auth/console/totp}: the authenticator code for a console sign-in with 2-step on. */
	public Mono<SignInResponse> completeConsoleTotp(ConsoleTotpRequest request, String clientIp) {
		return limit(SignInBudget.CODE_CHECK, clientIp).then(this.consoleTwoStep.verify(request.pendingToken(), request.code()))
			.flatMap(pending -> startSession(this.users.findById(pending.userId()), pending.device(), pending.inviteToken()));
	}

	/** Platform WEB is only for the console: an app sign-in sending it is 400. */
	private static void requireAppDevice(DeviceInfo device) {
		if (device != null && device.platform() == Platform.WEB) {
			throw new ApiException(ErrorCode.BAD_REQUEST, "Invalid request content.")
				.with("errors", List.of(Map.of("field", "device.platform", "message", "WEB is only for the Business console")));
		}
	}

	private Mono<Void> limit(SignInBudget budget, String clientIp) {
		return this.rateLimiter.check(budget.keyPrefix + clientIp, budget.perHour, SignInBudget.WINDOW);
	}

}
