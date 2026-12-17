package app.dual.dual_license_server.auth;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

import lombok.RequiredArgsConstructor;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.auth.dto.request.EmailVerifyRequest;
import app.dual.dual_license_server.auth.dto.request.IdTokenRequest;
import app.dual.dual_license_server.auth.dto.request.SocialSignUpRequest;
import app.dual.dual_license_server.auth.dto.response.SignInResponse;
import app.dual.dual_license_server.common.Hashes;
import app.dual.dual_license_server.common.exception.ApiException;
import app.dual.dual_license_server.common.exception.ErrorCode;
import app.dual.dual_license_server.common.ratelimit.RateLimiter;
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
@Service
@RequiredArgsConstructor
public class AuthService {

	static final Duration SIGN_UP_TOKEN_TTL = Duration.ofMinutes(10);

	private final EmailCodeService emailCodes;

	private final SocialTokenVerifier socialTokens;

	private final UserService users;

	private final SessionService sessions;

	private final SignUpTokenRepository signUpTokens;

	private final RateLimiter rateLimiter;

	private final ReactiveMongoTemplate mongo;

	private final Clock clock;

	/**
	 * {@code POST /v1/auth/email/verify}: checks the code, then signs in the user. A code requested
	 * with {@code SIGN_UP} creates the user if needed (linking if one appeared meanwhile); a
	 * {@code SIGN_IN} code never creates one (404 {@code /problems/account-not-found}). A
	 * matching {@code SIGN_UP} code needs {@code displayName}; it is checked before the code is
	 * used, so a missing name is 400 and the code still works (a wrong code is still 401).
	 */
	public Mono<SignInResponse> signInWithEmail(EmailVerifyRequest request, String clientIp) {
		return limit(SignInBudget.CODE_CHECK, clientIp)
			.then(this.emailCodes.verify(request.email(), request.code(), intent -> {
				if (intent == SignInIntent.SIGN_UP) {
					UserService.requireDisplayName(request.displayName());
				}
			}))
			.flatMap(verified -> {
				SignInIdentity identity = new SignInIdentity(Provider.EMAIL, verified.email(), verified.email(), true, null);
				Mono<User> user = this.users.findAndLink(identity)
					.switchIfEmpty(Mono.defer(() -> verified.maySignUp()
							? this.users.create(identity, UserService.requireDisplayName(request.displayName()))
							: Mono.error(new ApiException(ErrorCode.ACCOUNT_NOT_FOUND))));
				return startSession(user, request.device());
			});
	}

	/** {@code POST /v1/auth/oauth/google}. */
	public Mono<SignInResponse> signInWithGoogle(IdTokenRequest request, String clientIp) {
		return limit(SignInBudget.GOOGLE, clientIp).then(this.socialTokens.verifyGoogle(request.idToken()))
			.flatMap(identity -> social(identity, request.intent(), request.device(), request.displayName()));
	}

	/** {@code POST /v1/auth/oauth/apple}. */
	public Mono<SignInResponse> signInWithApple(IdTokenRequest request, String clientIp) {
		return limit(SignInBudget.APPLE, clientIp).then(this.socialTokens.verifyApple(request.idToken()))
			.flatMap(identity -> social(identity, request.intent(), request.device(), request.displayName()));
	}

	/**
	 * {@code POST /v1/auth/oauth/sign-up}: creates the account offered by a social
	 * {@code SIGN_IN} 404, from its single-use {@code signUpToken}, and signs in. The name is
	 * checked before the token is used, so a 400 leaves it usable.
	 */
	public Mono<SignInResponse> signUpWithSocial(SocialSignUpRequest request, String clientIp) {
		Query live = Query.query(Criteria.where("_id").is(Hashes.sha256(request.signUpToken()))
			.and("expiresAt").gt(this.clock.instant()));
		return limit(SignInBudget.SOCIAL_SIGN_UP, clientIp).then(this.mongo.findOne(live, SignUpToken.class))
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.INVALID_SIGN_UP_TOKEN)))
			.doOnNext(token -> displayName(request.displayName(), token.name()))
			.then(this.mongo.findAndRemove(live, SignUpToken.class))
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.INVALID_SIGN_UP_TOKEN)))
			.flatMap(token -> startSession(signUp(token.identity(), request.displayName()), request.device()));
	}

	/**
	 * {@code SIGN_IN}: the existing user (by identity, else linked by verified email), or 404
	 * {@code /problems/account-not-found} with a {@code signUpToken} when the token had a verified
	 * email. {@code SIGN_UP}: create, or 409 {@code /problems/account-exists}.
	 */
	private Mono<SignInResponse> social(SignInIdentity identity, SignInIntent intent, DeviceInfo device,
			String requestedName) {
		Mono<User> user = (intent == SignInIntent.SIGN_UP) ? signUp(identity, requestedName)
				: this.users.findAndLink(identity).switchIfEmpty(Mono.defer(() -> noAccount(identity)));
		return startSession(user, device);
	}

	/**
	 * Creates the user, unless the identity or its verified email already has one (409). The name
	 * is the request's, else the provider's, else 400.
	 */
	private Mono<User> signUp(SignInIdentity identity, String requestedName) {
		return this.users.exists(identity)
			.flatMap(exists -> exists ? Mono.error(new ApiException(ErrorCode.ACCOUNT_EXISTS))
					: Mono.fromCallable(() -> displayName(requestedName, identity.name()))
						.flatMap(name -> this.users.create(identity, name)));
	}

	private static String displayName(String requested, String fromProvider) {
		return UserService.requireDisplayName((requested == null || requested.isBlank()) ? fromProvider : requested);
	}

	/** 404, writing no user; offers a sign-up token only if sign-up could succeed (verified email). */
	private Mono<User> noAccount(SignInIdentity identity) {
		ApiException notFound = new ApiException(ErrorCode.ACCOUNT_NOT_FOUND);
		if (identity.verifiedEmail() == null) {
			return Mono.error(notFound);
		}
		String value = Hashes.randomToken();
		Instant expiresAt = this.clock.instant().plus(SIGN_UP_TOKEN_TTL);
		SignUpToken token = new SignUpToken(Hashes.sha256(value), identity.provider(), identity.subject(),
				identity.verifiedEmail(), identity.name(), expiresAt);
		return this.signUpTokens.insert(token).then(Mono.error(notFound.with("signUpToken", value)));
	}

	private Mono<SignInResponse> startSession(Mono<User> user, DeviceInfo device) {
		return user.flatMap(UserService::requireActive).flatMap(active -> this.sessions.signIn(active, device));
	}

	private Mono<Void> limit(SignInBudget budget, String clientIp) {
		return this.rateLimiter.check(budget.keyPrefix + clientIp, budget.perHour, SignInBudget.WINDOW);
	}

}
