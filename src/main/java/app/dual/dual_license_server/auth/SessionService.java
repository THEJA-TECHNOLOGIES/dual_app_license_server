package app.dual.dual_license_server.auth;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.auth.dto.request.CompleteRequest;
import app.dual.dual_license_server.auth.dto.request.RefreshRequest;
import app.dual.dual_license_server.auth.dto.response.SignInResponse;
import app.dual.dual_license_server.auth.mapper.AuthMapper;
import app.dual.dual_license_server.business.MembershipService;
import app.dual.dual_license_server.common.Hashes;
import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.common.ReviewAccount;
import app.dual.dual_license_server.common.exception.ApiException;
import app.dual.dual_license_server.common.exception.ErrorCode;
import app.dual.dual_license_server.common.ratelimit.RateLimiter;
import app.dual.dual_license_server.common.security.AccessToken;
import app.dual.dual_license_server.common.security.CurrentPrincipal;
import app.dual.dual_license_server.common.security.TokenService;
import app.dual.dual_license_server.device.Device;
import app.dual.dual_license_server.device.Device.Platform;
import app.dual.dual_license_server.device.Device.RevokedReason;
import app.dual.dual_license_server.device.DeviceInfo;
import app.dual.dual_license_server.device.DeviceService;
import app.dual.dual_license_server.user.User;
import app.dual.dual_license_server.user.UserActivityDay;
import app.dual.dual_license_server.user.UserService;

/**
 * Sessions of a known user: register the device under the plan limit and issue tokens, finish a
 * sign-in that stopped at the device limit, refresh, and log out.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SessionService {

	static final Duration PENDING_SIGN_IN_TTL = Duration.ofMinutes(5);

	private final UserService users;

	private final DeviceService devices;

	private final MembershipService memberships;

	private final TokenService tokens;

	private final PendingSignInRepository pendingSignIns;

	private final RateLimiter rateLimiter;

	private final ReactiveMongoTemplate mongo;

	private final AuthMapper mapper;

	private final ReviewAccount reviewAccount;

	private final Clock clock;

	/**
	 * Registers the device and issues tokens for an active user. At the device limit this errors
	 * with 409 {@code /problems/device-limit} carrying a {@code pendingSignIn} for {@link #complete}.
	 * A suspended Business member or Business is refused first (403). The store review account never
	 * stops at the limit: its longest unused device is signed out instead.
	 */
	public Mono<SignInResponse> signIn(User user, DeviceInfo info) {
		return this.memberships.check(user)
			.flatMap(access -> consoleOnly(access, info.platform()).thenReturn(access))
			.flatMap(access -> register(user, info)
				.onErrorResume(error -> ApiException.is(error, ErrorCode.DEVICE_LIMIT),
						error -> createPendingSignIn(user, info)
							.flatMap(value -> Mono.error(((ApiException) error).with("pendingSignIn", value))))
				.flatMap(device -> issueTokens(user, device, access)))
			.doOnNext(this::recordActivityDay)
			.map(this.mapper::toResponse);
	}

	/**
	 * {@code POST /v1/auth/complete}: removes {@code removeDeviceId} (with its refresh tokens),
	 * registers the waiting device, and issues tokens. The pending value works once; a device that
	 * is not the user's gives 404 and leaves the pending value usable.
	 */
	public Mono<SignInResponse> complete(CompleteRequest request, String clientIp) {
		String id = Hashes.sha256(request.pendingSignIn());
		Instant now = this.clock.instant();
		Query live = Query.query(Criteria.where("_id").is(id).and("expiresAt").gt(now));
		return limit(SignInBudget.COMPLETE, clientIp).then(this.mongo.findOne(live, PendingSignIn.class))
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.INVALID_PENDING_SIGN_IN)))
			// Check the account before claiming or removing anything.
			.flatMap(pending -> this.users.findById(pending.userId())
				.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.INVALID_PENDING_SIGN_IN)))
				.flatMap(UserService::requireActive)
				.flatMap(user -> this.devices.isActiveDeviceOf(user.id(), request.removeDeviceId())
					.flatMap(owned -> owned ? Mono.just(user) : Mono.error(new ApiException(ErrorCode.DEVICE_NOT_FOUND))))
				// Claim the pending sign-in atomically, so it works only once.
				.flatMap(user -> this.mongo.findAndRemove(live, PendingSignIn.class)
					.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.INVALID_PENDING_SIGN_IN)))
					.flatMap(_ -> this.devices.remove(user.id(), request.removeDeviceId(), RevokedReason.REMOVED))
					.then(Mono.defer(() -> signIn(user, pending.device())))));
	}

	/**
	 * {@code POST /v1/auth/refresh}: rotates the refresh token and returns a new pair with the
	 * user's current plan. Errors as {@link TokenService#rotate} does, and with 403
	 * {@code /problems/account-disabled} for a disabled user. The status is checked before
	 * rotation, so a disabled user's token is neither used up nor replaced; the check after
	 * rotation only covers a user disabled in between. A suspended member or Business is refused
	 * (403, with the reason) the same way, before rotation. A token of a device wiped after it was
	 * issued is 403 {@code /problems/device-wiped}, even though it is revoked. A removed device is
	 * 403 {@code /problems/device-removed}, after the account checks.
	 */
	public Mono<SignInResponse> refresh(RefreshRequest request) {
		String refreshToken = request.refreshToken();
		Mono<Void> notDisabled = this.tokens.ownerOf(refreshToken)
			.flatMap(this.users::findById)
			.flatMap(user -> user.isActive() ? this.memberships.check(user).then()
					: Mono.error(new ApiException(ErrorCode.ACCOUNT_DISABLED)));
		Mono<Void> notWiped = this.tokens.find(refreshToken)
			.flatMap(token -> this.devices.checkWipe(token.deviceId(), token.createdAt()));
		Mono<Void> notRemoved = this.tokens.find(refreshToken).flatMap(token -> this.devices.checkRemoved(token.deviceId()));
		return notWiped.then(notDisabled).then(notRemoved).then(this.tokens.rotate(refreshToken))
			.flatMap(rotation -> this.users.findById(rotation.userId())
				.filter(User::isActive)
				.switchIfEmpty(this.tokens.revokeFamily(rotation.refreshToken().familyId())
					.then(Mono.error(new ApiException(ErrorCode.ACCOUNT_DISABLED))))
				.flatMap(user -> this.memberships.check(user)
					.flatMap(access -> this.devices.touch(rotation.deviceId())
						// The app session of a member without a seat ends here (the new refresh token is never handed out).
						.flatMap(device -> consoleOnly(access, device.platform())
							.onErrorResume(error -> this.tokens.revokeFamily(rotation.refreshToken().familyId()).then(Mono.error(error)))
							.thenReturn(device))
						.map(device -> new SignInResult(user, device, accessToken(user, device, access),
								rotation.refreshToken())))))
			.doOnNext(this::recordActivityDay)
			.map(this.mapper::toResponse);
	}

	/**
	 * {@code POST /v1/auth/logout}: revokes the calling device and its refresh tokens (as
	 * {@code DELETE /v1/devices/{id}} does), which frees its slot and makes its access token fail.
	 */
	public Mono<Void> logout(CurrentPrincipal principal) {
		return this.devices.remove(principal.userId(), principal.deviceId(), RevokedReason.SIGNED_OUT);
	}

	/** Billing members and members without a seat use only the console: any other device is 403, see {@link MembershipService#requireSeat}. */
	private static Mono<Void> consoleOnly(MembershipService.Access access, Platform platform) {
		return (platform != Platform.WEB) ? MembershipService.requireSeat(access) : Mono.empty();
	}

	/** One refresh-token family per device: a new sign-in ends the device's earlier session. */
	private Mono<SignInResult> issueTokens(User user, Device device, MembershipService.Access business) {
		AccessToken access = accessToken(user, device, business);
		return this.tokens.revokeDevice(device.id())
			.then(this.tokens.startFamily(user.id(), device.id()))
			.flatMap(refresh -> this.users.recordSignIn(user)
				.map(saved -> new SignInResult(saved, device, access, refresh)));
	}

	/** Access token with the member's {@code biz} and {@code brole} (none for Personal users). */
	private AccessToken accessToken(User user, Device device, MembershipService.Access business) {
		String role = (business.businessRole() != null) ? business.businessRole().name() : null;
		return this.tokens.issueAccessToken(user.id(), device.id(), user.planCode(), user.edition(), business.businessId(),
				role);
	}

	/**
	 * Makes sure a {@code user_activity_days} row exists for the user and today (IST, {@link UserActivityDay#ACTIVITY_ZONE}): inserted if
	 * missing, never updated. Fire-and-forget, so it never fails or delays the sign-in; errors
	 * (including a duplicate-key race between two upserts) are only logged.
	 */
	private void recordActivityDay(SignInResult result) {
		Instant now = this.clock.instant();
		Query today = Query.query(Criteria.where("userId").is(result.user().id())
			.and("day").is(LocalDate.ofInstant(now, UserActivityDay.ACTIVITY_ZONE).toString()));
		Update insertOnly = new Update().setOnInsert("_id", Ids.newId())
			.setOnInsert("platform", result.device().platform())
			.setOnInsert("appVersion", result.device().appVersion())
			.setOnInsert("firstSeenAt", now)
			.setOnInsert("edition", result.user().edition())
			.setOnInsert("businessId", result.user().businessId());
		Mono.defer(() -> this.mongo.upsert(today, insertOnly, UserActivityDay.class))
			.subscribe(null, error -> log.warn("Could not record activity day: {}", error.toString()));
	}

	private Mono<Device> register(User user, DeviceInfo info) {
		Mono<Device> device = this.devices.registerOrReuse(user.id(), user.planCode(), info);
		if (user.edition() == User.Edition.BUSINESS || !this.reviewAccount.is(user.email())) {
			return device;
		}
		return device.onErrorResume(error -> ApiException.is(error, ErrorCode.DEVICE_LIMIT),
				error -> this.devices.signOutLongestUnused(user.id())
					.flatMap(freed -> freed ? register(user, info) : Mono.error(error)));
	}

	private Mono<String> createPendingSignIn(User user, DeviceInfo info) {
		String value = Hashes.randomToken();
		PendingSignIn pending = new PendingSignIn(Hashes.sha256(value), user.id(), info,
				this.clock.instant().plus(PENDING_SIGN_IN_TTL));
		return this.pendingSignIns.insert(pending).thenReturn(value);
	}

	private Mono<Void> limit(SignInBudget budget, String clientIp) {
		return this.rateLimiter.check(budget.keyPrefix + clientIp, budget.perHour, SignInBudget.WINDOW);
	}

}
