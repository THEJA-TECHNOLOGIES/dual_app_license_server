package app.dual.dual_license_server.device;

import java.time.Clock;
import java.time.Instant;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.common.ApiProblem;
import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.common.PlanProperties;
import app.dual.dual_license_server.common.security.TokenService;

/** Registers devices at sign-in and enforces the plan's device limit on the server. */
@Service
public class DeviceService {

	private final DeviceRepository devices;

	private final PlanProperties plans;

	private final TokenService tokens;

	private final Clock clock;

	public DeviceService(DeviceRepository devices, PlanProperties plans, TokenService tokens, Clock clock) {
		this.devices = devices;
		this.plans = plans;
		this.tokens = tokens;
		this.clock = clock;
	}

	/**
	 * Removes one of the user's active devices: marks it revoked (so its access tokens stop
	 * working) and revokes its refresh tokens. A device that is not an active device of this
	 * user errors with 404 {@code /problems/device-not-found}.
	 */
	public Mono<Void> remove(String userId, String deviceId) {
		return this.devices.findByIdAndUserId(deviceId, userId)
			.filter(Device::isActive)
			.switchIfEmpty(Mono.error(() -> ApiProblem.of(HttpStatus.NOT_FOUND, "/problems/device-not-found",
					"Device not found", "No such device on your account.")))
			.flatMap(device -> this.devices.save(device.revoked(this.clock.instant())))
			.then(this.tokens.revokeDevice(deviceId));
	}

	/** The user's active devices, oldest first. */
	public Flux<Device> listActive(String userId) {
		return this.devices.findByUserIdAndRevokedAtIsNullOrderByCreatedAtAsc(userId);
	}

	/** Records that the device was just used (on refresh). */
	public Mono<Void> touch(String deviceId) {
		return this.devices.findById(deviceId)
			.flatMap(device -> this.devices.save(device.seenAt(this.clock.instant())))
			.then();
	}

	/** True when {@code deviceId} is an active device of {@code userId}. */
	public Mono<Boolean> isActiveDeviceOf(String userId, String deviceId) {
		return this.devices.findByIdAndUserId(deviceId, userId).map(Device::isActive).defaultIfEmpty(false);
	}

	/**
	 * Returns the user's device for this install, creating it if needed. Signing in again from
	 * an active install reuses its record. A new install, or a removed one coming back, needs a
	 * free slot: if the user already has as many active devices as the plan allows, this
	 * errors with {@link DeviceLimitException}.
	 * <p>
	 * Two new installs signing in at the same instant could both pass the count; acceptable
	 * for now (the limit is enforced again on the next sign-in).
	 */
	public Mono<Device> registerOrReuse(String userId, String planCode, DeviceInfo info) {
		Instant now = this.clock.instant();
		return this.devices.findByUserIdAndInstallId(userId, info.installId())
			.flatMap(existing -> existing.isActive()
					? this.devices.save(existing.seenAgain(info, now))
					: withinLimit(userId, planCode).then(this.devices.save(existing.seenAgain(info, now))))
			.switchIfEmpty(Mono.defer(() -> withinLimit(userId, planCode).then(insertNew(userId, info, now))));
	}

	private Mono<Void> withinLimit(String userId, String planCode) {
		int max = this.plans.maxDevices(planCode);
		return this.devices.findByUserIdAndRevokedAtIsNullOrderByCreatedAtAsc(userId)
			.collectList()
			.flatMap(active -> active.size() >= max ? Mono.error(new DeviceLimitException(max, active)) : Mono.empty());
	}

	private Mono<Device> insertNew(String userId, DeviceInfo info, Instant now) {
		Device device = new Device(Ids.newId(), userId, info.installId(), info.platform(), info.model(),
				info.appVersion(), now, now, null);
		return this.devices.insert(device)
			// The same install signed in twice at once: the other request created it; reuse it.
			.onErrorResume(DuplicateKeyException.class,
					_ -> this.devices.findByUserIdAndInstallId(userId, info.installId()));
	}

}
