package app.dual.dual_license_server.device;

import java.time.Clock;
import java.time.Instant;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.common.PlanProperties;

/** Registers devices at sign-in and enforces the plan's device limit on the server. */
@Service
public class DeviceService {

	private final DeviceRepository devices;

	private final PlanProperties plans;

	private final Clock clock;

	public DeviceService(DeviceRepository devices, PlanProperties plans, Clock clock) {
		this.devices = devices;
		this.plans = plans;
		this.clock = clock;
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
					ex -> this.devices.findByUserIdAndInstallId(userId, info.installId()));
	}

}
