package app.dual.dual_license_server.auth;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.ReactiveTransactionManager;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.common.ApiProblem;
import app.dual.dual_license_server.common.Hashes;
import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.common.security.AccessToken;
import app.dual.dual_license_server.common.security.TokenService;
import app.dual.dual_license_server.device.Device;
import app.dual.dual_license_server.device.DeviceInfo;
import app.dual.dual_license_server.device.DeviceLimitException;
import app.dual.dual_license_server.device.DeviceService;
import app.dual.dual_license_server.user.Identity;
import app.dual.dual_license_server.user.IdentityRepository;
import app.dual.dual_license_server.user.User;
import app.dual.dual_license_server.user.UserRepository;

/**
 * The part of sign-in shared by email codes, Google and Apple: find or create the user, register
 * the device under the plan limit, and issue tokens.
 */
@Service
public class AuthService {

	static final Duration PENDING_SIGN_IN_TTL = Duration.ofMinutes(5);

	private final UserRepository users;

	private final IdentityRepository identities;

	private final DeviceService devices;

	private final TokenService tokens;

	private final PendingSignInRepository pendingSignIns;

	private final ReactiveMongoTemplate mongo;

	private final TransactionalOperator transactional;

	private final Clock clock;

	public AuthService(UserRepository users, IdentityRepository identities, DeviceService devices, TokenService tokens,
			PendingSignInRepository pendingSignIns, ReactiveMongoTemplate mongo, ReactiveTransactionManager transactions,
			Clock clock) {
		this.users = users;
		this.identities = identities;
		this.devices = devices;
		this.tokens = tokens;
		this.pendingSignIns = pendingSignIns;
		this.mongo = mongo;
		this.transactional = TransactionalOperator.create(transactions);
		this.clock = clock;
	}

	/**
	 * Signs in a verified identity on a device. At the device limit this errors with
	 * {@link DeviceLimitException} carrying a {@code pendingSignIn} for {@link #completeAfterRemoval}.
	 */
	public Mono<SignInResult> completeSignIn(SignInIdentity identity, DeviceInfo device) {
		return completeSignIn(identity, device, true);
	}

	/**
	 * Signs in; with {@code mayCreate} false (an email code requested for sign-in) an unknown user
	 * is 404 {@code /problems/account-not-found} and nothing is written.
	 */
	public Mono<SignInResult> completeSignIn(SignInIdentity identity, DeviceInfo device, boolean mayCreate) {
		return resolveUser(identity, mayCreate).flatMap(AuthService::requireActive)
			.flatMap(user -> signInDevice(user, device));
	}

	/** Errors with 403 {@code /problems/account-disabled} unless the user is active. */
	public static Mono<User> requireActive(User user) {
		return user.isActive() ? Mono.just(user) : Mono.error(accountDisabled());
	}

	/**
	 * Finishes a sign-in that stopped at the device limit: removes {@code removeDeviceId} (with
	 * its refresh tokens), registers the waiting device, and issues tokens. The pending value
	 * works once; a device that is not the user's gives 404 and leaves the pending value usable.
	 */
	public Mono<SignInResult> completeAfterRemoval(String pendingSignIn, String removeDeviceId) {
		String id = Hashes.sha256(pendingSignIn);
		Instant now = this.clock.instant();
		Query live = Query.query(Criteria.where("_id").is(id).and("expiresAt").gt(now));
		return this.mongo.findOne(live, PendingSignIn.class)
			.switchIfEmpty(Mono.error(AuthService::invalidPendingSignIn))
			// Check the account before claiming or removing anything.
			.flatMap(pending -> this.users.findById(pending.userId())
				.switchIfEmpty(Mono.error(AuthService::invalidPendingSignIn))
				.flatMap(AuthService::requireActive)
				.flatMap(user -> this.devices.isActiveDeviceOf(user.id(), removeDeviceId)
					.flatMap(owned -> owned ? Mono.just(user) : Mono.error(deviceNotFound())))
				// Claim the pending sign-in atomically, so it works only once.
				.flatMap(user -> this.mongo.findAndRemove(live, PendingSignIn.class)
					.switchIfEmpty(Mono.error(AuthService::invalidPendingSignIn))
					.flatMap(claimed -> this.devices.remove(user.id(), removeDeviceId))
					.then(Mono.defer(() -> signInDevice(user, pending.device())))));
	}

	/**
	 * Rotates a refresh token and returns a new pair with the user's current plan. Errors as
	 * {@link TokenService#rotate} does, and with 403 {@code /problems/account-disabled} for a
	 * disabled user. The status is checked before rotation, so a disabled user's token is neither
	 * used up nor replaced; the check after rotation only covers a user disabled in between.
	 */
	public Mono<SignInResult> refresh(String refreshToken) {
		Mono<Void> notDisabled = this.tokens.ownerOf(refreshToken)
			.flatMap(this.users::findById)
			.filter(user -> !user.isActive())
			.flatMap(user -> Mono.<Void>error(accountDisabled()));
		return notDisabled.then(this.tokens.rotate(refreshToken)).flatMap(rotation -> this.users.findById(rotation.userId())
			.filter(User::isActive)
			.switchIfEmpty(this.tokens.revokeFamily(rotation.refreshToken().familyId()).then(Mono.error(accountDisabled())))
			.flatMap(user -> this.devices.touch(rotation.deviceId())
				.thenReturn(SignInResult.of(user, rotation.deviceId(),
						this.tokens.issueAccessToken(user.id(), rotation.deviceId(), user.planCode()),
						rotation.refreshToken()))));
	}

	/**
	 * Signs the calling device out: revokes it and its refresh tokens (as
	 * {@code DELETE /v1/devices/{id}} does), which frees its slot and makes its access token fail.
	 */
	public Mono<Void> logout(String userId, String deviceId) {
		return this.devices.remove(userId, deviceId);
	}

	/**
	 * Finds the user for this identity, else links it to the user with the same verified email,
	 * else creates one (only when {@code mayCreate}).
	 */
	Mono<User> resolveUser(SignInIdentity identity, boolean mayCreate) {
		Mono<User> resolve = findByIdentity(identity)
			.switchIfEmpty(Mono.defer(() -> linkOrCreate(identity, mayCreate)));
		return this.transactional.transactional(resolve)
			// Two first sign-ins of the same identity at once: the other one created it.
			.onErrorResume(DuplicateKeyException.class, ex -> findByIdentity(identity));
	}

	private Mono<User> findByIdentity(SignInIdentity identity) {
		return this.identities.findByProviderAndSubject(identity.provider(), identity.subject())
			.flatMap(found -> this.users.findById(found.userId()));
	}

	private Mono<User> linkOrCreate(SignInIdentity identity, boolean mayCreate) {
		Instant now = this.clock.instant();
		String email = identity.emailVerified() ? identity.email() : null;
		Mono<User> byEmail = (email != null) ? this.users.findByEmail(email) : Mono.empty();
		Mono<User> create = mayCreate
				? Mono.defer(() -> this.users
					.insert(new User(Ids.newId(), email, User.Status.ACTIVE, User.DEFAULT_PLAN, now, null)))
				: Mono.error(EmailCodeService::accountNotFound);
		return byEmail.switchIfEmpty(create)
			.flatMap(user -> this.identities
				.insert(new Identity(Ids.newId(), user.id(), identity.provider(), identity.subject(), now))
				.thenReturn(user));
	}

	private Mono<SignInResult> signInDevice(User user, DeviceInfo info) {
		return this.devices.registerOrReuse(user.id(), user.planCode(), info)
			.onErrorResume(DeviceLimitException.class,
					limit -> createPendingSignIn(user, info).flatMap(value -> Mono.error(limit.withPendingSignIn(value))))
			.flatMap(device -> issueTokens(user, device));
	}

	/** One refresh-token family per device: a new sign-in ends the device's earlier session. */
	private Mono<SignInResult> issueTokens(User user, Device device) {
		Instant now = this.clock.instant();
		AccessToken access = this.tokens.issueAccessToken(user.id(), device.id(), user.planCode());
		return this.tokens.revokeDevice(device.id())
			.then(this.tokens.startFamily(user.id(), device.id()))
			.flatMap(refresh -> this.users.save(user.withLastSignInAt(now))
				.map(saved -> SignInResult.of(saved, device.id(), access, refresh)));
	}

	private Mono<String> createPendingSignIn(User user, DeviceInfo info) {
		String value = Hashes.randomToken();
		PendingSignIn pending = new PendingSignIn(Hashes.sha256(value), user.id(), info,
				this.clock.instant().plus(PENDING_SIGN_IN_TTL));
		return this.pendingSignIns.insert(pending).thenReturn(value);
	}

	static RuntimeException invalidPendingSignIn() {
		return ApiProblem.of(HttpStatus.UNAUTHORIZED, "/problems/invalid-pending-sign-in", "Sign-in expired",
				"This sign-in can no longer be completed. Sign in again.");
	}

	static RuntimeException accountDisabled() {
		return ApiProblem.of(HttpStatus.FORBIDDEN, "/problems/account-disabled", "Account disabled",
				"This account is disabled.");
	}

	static RuntimeException deviceNotFound() {
		return ApiProblem.of(HttpStatus.NOT_FOUND, "/problems/device-not-found", "Device not found",
				"No such device on your account.");
	}

}
