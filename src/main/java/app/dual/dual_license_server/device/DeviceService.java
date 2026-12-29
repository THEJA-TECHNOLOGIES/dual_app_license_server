package app.dual.dual_license_server.device;

import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.billing.PlanCatalog;
import app.dual.dual_license_server.business.Business;
import app.dual.dual_license_server.business.MembershipService;
import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.common.PlanProperties;
import app.dual.dual_license_server.common.exception.ApiException;
import app.dual.dual_license_server.common.exception.ErrorCode;
import app.dual.dual_license_server.common.security.TokenService;
import app.dual.dual_license_server.device.Device.Platform;
import app.dual.dual_license_server.device.Device.RevokedReason;
import app.dual.dual_license_server.device.dto.response.DeviceResponse;
import app.dual.dual_license_server.device.event.DeviceAddedEvent;
import app.dual.dual_license_server.device.mapper.DeviceMapper;
import app.dual.dual_license_server.linkedaccount.LinkedAccountDeviceRepository;
import app.dual.dual_license_server.user.ProductEvent;
import app.dual.dual_license_server.user.ProductEventService;

/** Registers devices at sign-in and enforces the plan's device limit on the server. */
@Slf4j
@Service
@RequiredArgsConstructor
public class DeviceService {

	private final DeviceRepository devices;

	private final PlanCatalog plans;

	private final TokenService tokens;

	private final DeviceMapper mapper;

	private final MembershipService memberships;

	private final LinkedAccountDeviceRepository linkedAccountDevices;

	private final ApplicationEventPublisher events;

	private final ReactiveMongoTemplate mongo;

	private final ProductEventService productEvents;

	private final Clock clock;

	/** {@code GET /v1/devices}: the user's active devices, oldest first, the caller's marked current. */
	public Flux<DeviceResponse> list(String userId, String currentDeviceId) {
		return this.devices.findByUserIdAndRevokedAtIsNullOrderByCreatedAtAsc(userId)
			.map(device -> this.mapper.toResponse(device, currentDeviceId));
	}

	/** {@code DELETE /v1/devices/{id}}: removing the calling device itself is a sign-out. */
	public Mono<Void> removeFrom(String currentDeviceId, String userId, String deviceId) {
		return remove(userId, deviceId, deviceId.equals(currentDeviceId) ? RevokedReason.SIGNED_OUT : RevokedReason.REMOVED);
	}

	/**
	 * Removes one of the user's active devices: marks it revoked (so its access tokens stop
	 * working) and revokes its refresh tokens. A device that is not an active device of this
	 * user errors with 404 {@code /problems/device-not-found}.
	 */
	public Mono<Void> remove(String userId, String deviceId, RevokedReason reason) {
		log.info("Removing device: userId={}, deviceId={}, reason={}", userId, deviceId, reason);
		return this.devices.findByIdAndUserId(deviceId, userId)
			.filter(Device::isActive)
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.DEVICE_NOT_FOUND)))
			.flatMap(device -> this.devices.save(device.revoked(this.clock.instant(), reason)))
			.then(this.tokens.revokeDevice(deviceId))
			.then(this.linkedAccountDevices.deleteByDeviceId(deviceId))
			.then();
	}

	/** Records that the device was just used (on refresh) and returns it. */
	public Mono<Device> touch(String deviceId) {
		return this.devices.findById(deviceId).flatMap(device -> this.devices.save(device.withLastSeenAt(this.clock.instant())));
	}

	/** Revokes all of the user's active devices and their refresh tokens (user suspended, disabled, removed or deleted). */
	public Mono<Void> revokeAll(String userId, RevokedReason reason) {
		log.info("Revoking all devices: userId={}, reason={}", userId, reason);
		return this.devices.findByUserIdAndRevokedAtIsNullOrderByCreatedAtAsc(userId)
			.concatMap(device -> this.devices.save(device.revoked(this.clock.instant(), reason))
				.then(this.tokens.revokeDevice(device.id()))
				.then(this.linkedAccountDevices.deleteByDeviceId(device.id())))
			.then();
	}

	/** Revokes the user's active app devices (not console WEB sessions) and their refresh tokens (role changed to Billing). */
	public Mono<Void> revokeAppDevices(String userId) {
		return this.devices.findByUserIdAndRevokedAtIsNullOrderByCreatedAtAsc(userId)
			.filter(device -> device.platform() != Platform.WEB)
			.concatMap(device -> this.devices.save(device.revoked(this.clock.instant(), RevokedReason.SIGNED_OUT))
				.then(this.tokens.revokeDevice(device.id()))
				.then(this.linkedAccountDevices.deleteByDeviceId(device.id())))
			.then();
	}

	/**
	 * Remote wipe: marks each active app device of the user with {@code wipeRequestedAt} and
	 * revokes it with its refresh tokens. The device learns it on its next refresh (see
	 * {@link #checkWipe}). Returns the wiped devices.
	 */
	public Mono<List<Device>> wipeAppDevices(String userId) {
		Instant now = this.clock.instant();
		return this.devices.findByUserIdAndRevokedAtIsNullOrderByCreatedAtAsc(userId)
			.filter(device -> device.platform() != Platform.WEB)
			.concatMap(device -> this.devices.save(device.withWipeRequestedAt(now).withWipeDeliveredAt(null).revoked(now, RevokedReason.WIPED))
				.flatMap(saved -> this.tokens.revokeDevice(saved.id())
					.then(this.linkedAccountDevices.deleteByDeviceId(saved.id()))
					.thenReturn(saved)))
			.collectList();
	}

	/**
	 * 403 {@code /problems/device-wiped} when the device was wiped after this refresh token was
	 * issued (a new sign-in from the same install afterwards works); records delivery once.
	 */
	public Mono<Void> checkWipe(String deviceId, Instant tokenCreatedAt) {
		return this.devices.findById(deviceId)
			.filter(device -> device.wipeRequestedAt() != null && !tokenCreatedAt.isAfter(device.wipeRequestedAt()))
			.flatMap(device -> ((device.wipeDeliveredAt() == null)
					? this.devices.save(device.withWipeDeliveredAt(this.clock.instant())).then() : Mono.<Void>empty())
				.then(Mono.<Void>error(new ApiException(ErrorCode.DEVICE_WIPED))));
	}

	/** 403 {@code /problems/device-removed} when the device was removed and has not signed in again. */
	public Mono<Void> checkRemoved(String deviceId) {
		return this.devices.findById(deviceId)
			.filter(Device::isRemoved)
			.flatMap(_ -> Mono.error(new ApiException(ErrorCode.DEVICE_REMOVED)));
	}

	/** A member's active app devices, plus wiped ones that have not received the wipe yet. */
	public Mono<List<Device>> memberDevices(String userId) {
		Query query = Query.query(Criteria.where("userId").is(userId).and("platform").ne(Platform.WEB)
			.orOperator(Criteria.where("revokedAt").isNull(),
					Criteria.where("wipeRequestedAt").ne(null).and("wipeDeliveredAt").isNull()))
			.with(Sort.by("createdAt"));
		return this.mongo.find(query, Device.class).collectList();
	}

	/** Active app devices of the user (console sessions on WEB not counted). */
	public Mono<Long> countAppDevices(String userId) {
		return this.devices.findByUserIdAndRevokedAtIsNullOrderByCreatedAtAsc(userId)
			.filter(device -> device.platform() != Platform.WEB)
			.count();
	}

	/** Signs out the user's longest unused app device; false when there is none. */
	public Mono<Boolean> signOutLongestUnused(String userId) {
		return this.devices.findByUserIdAndRevokedAtIsNullOrderByCreatedAtAsc(userId)
			.filter(device -> device.platform() != Platform.WEB)
			.sort(Comparator.comparing(Device::lastSeenAt))
			.next()
			.flatMap(device -> remove(userId, device.id(), RevokedReason.SIGNED_OUT).thenReturn(true))
			.defaultIfEmpty(false);
	}

	/** True when the device is a console (WEB) session. */
	public Mono<Boolean> isWeb(String deviceId) {
		return this.devices.findById(deviceId).map(device -> device.platform() == Platform.WEB).defaultIfEmpty(false);
	}

	/** True when {@code deviceId} is an active device of {@code userId}. */
	public Mono<Boolean> isActiveDeviceOf(String userId, String deviceId) {
		return this.devices.findByIdAndUserId(deviceId, userId).map(Device::isActive).defaultIfEmpty(false);
	}

	/**
	 * Returns the user's device for this install, creating it if needed. Signing in again from
	 * an active install reuses its record. A new install, or a removed one coming back, needs a
	 * free slot: if the user already has as many active devices as the plan allows, this errors
	 * with 409 {@code /problems/device-limit} listing them. Unlimited plans skip the count. Console
	 * (WEB) devices never count and never need a slot.
	 * <p>
	 * Two new installs signing in at the same instant could both pass the count; acceptable
	 * for now (the limit is enforced again on the next sign-in).
	 */
	public Mono<Device> registerOrReuse(String userId, String planCode, DeviceInfo info) {
		Instant now = this.clock.instant();
		return this.devices.findByUserIdAndInstallId(userId, info.installId())
			.flatMap(existing -> existing.isActive()
					? this.devices.save(existing.seenAgain(info, now))
					: withinLimit(userId, planCode, info).then(this.devices.save(existing.seenAgain(info, now))))
			.switchIfEmpty(Mono.defer(() -> withinLimit(userId, planCode, info).then(insertNew(userId, info, now))));
	}

	/**
	 * The user's app device limit ({@value PlanProperties#UNLIMITED} = none): the plan's, or for a
	 * Business member the smaller of the plan's and the policy's {@code maxDevicesPerMember}.
	 */
	public Mono<Integer> deviceLimit(String userId, String planCode) {
		int plan = this.plans.maxDevices(planCode);
		return this.memberships.policy(userId)
			.mapNotNull(Business.Policy::maxDevicesPerMember)
			.map(policy -> (plan == PlanProperties.UNLIMITED) ? policy : Math.min(plan, policy))
			.defaultIfEmpty(plan);
	}

	private Mono<Void> withinLimit(String userId, String planCode, DeviceInfo info) {
		if (info.platform() == Platform.WEB) {
			return Mono.empty();
		}
		return deviceLimit(userId, planCode)
			.filter(max -> max != PlanProperties.UNLIMITED)
			.flatMap(max -> countWithin(userId, max, info.platform()));
	}

	private Mono<Void> countWithin(String userId, int max, Platform platform) {
		return this.devices.findByUserIdAndRevokedAtIsNullOrderByCreatedAtAsc(userId)
			.filter(device -> device.platform() != Platform.WEB)
			.collectList()
			.flatMap(active -> active.size() < max ? Mono.empty()
					: this.productEvents.limitHit(userId, ProductEvent.Type.DEVICE_LIMIT_HIT, "DEVICES", platform)
						.then(Mono.error(new ApiException(ErrorCode.DEVICE_LIMIT,
							"Your plan allows " + max + " device(s). Remove one to sign in here.")
						.with("maxDevices", max)
						.with("devices", this.mapper.toSummaries(active)))));
	}

	private Mono<Device> insertNew(String userId, DeviceInfo info, Instant now) {
		Device device = Device.builder()
			.id(Ids.newId())
			.userId(userId)
			.installId(info.installId())
			.platform(info.platform())
			.model(info.model())
			.appVersion(info.appVersion())
			.osVersion(info.osVersion())
			.createdAt(now)
			.lastSeenAt(now)
			.build();
		return this.devices.insert(device)
			.doOnNext(saved -> this.events
				.publishEvent(new DeviceAddedEvent(userId, saved.id(), saved.platform(), saved.model())))
			// The same install signed in twice at once: the other request created it; reuse it.
			.onErrorResume(DuplicateKeyException.class,
					_ -> this.devices.findByUserIdAndInstallId(userId, info.installId()));
	}

}
