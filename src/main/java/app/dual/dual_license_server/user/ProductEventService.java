package app.dual.dual_license_server.user;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.common.ratelimit.RateLimiter;
import app.dual.dual_license_server.common.security.CurrentPrincipal;
import app.dual.dual_license_server.device.Device;
import app.dual.dual_license_server.device.Device.Platform;
import app.dual.dual_license_server.user.ProductEvent.Type;
import app.dual.dual_license_server.user.dto.request.UpgradeViewedRequest;

/**
 * Writes {@code product_events}: one per user, type and IST day (later ones that day are ignored).
 * A failed write is only logged, so it never fails the request that caused it.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProductEventService {

	static final int UPGRADE_VIEWS_PER_HOUR = 60;

	private final ReactiveMongoTemplate mongo;

	private final UserRepository users;

	private final RateLimiter rateLimiter;

	private final Clock clock;

	/** {@code POST /v1/events/upgrade-viewed}: 60 per hour per user (429 {@code /problems/rate-limited}). */
	public Mono<Void> upgradeViewed(CurrentPrincipal principal, UpgradeViewedRequest request) {
		return this.rateLimiter.check("upgrade-viewed:" + principal.userId(), UPGRADE_VIEWS_PER_HOUR, Duration.ofHours(1))
			.then(this.mongo.findById(principal.deviceId(), Device.class)
				.map(device -> Optional.ofNullable(device.platform()))
				.defaultIfEmpty(Optional.empty()))
			.flatMap(platform -> record(principal.userId(), Type.UPGRADE_VIEWED, request.source().name(), platform.orElse(null)));
	}

	/** A device or plan limit was hit ({@code source} names the limit); never errors. */
	public Mono<Void> limitHit(String userId, Type type, String source, Platform platform) {
		return record(userId, type, source, platform);
	}

	private Mono<Void> record(String userId, Type type, String source, Platform platform) {
		Instant now = this.clock.instant();
		Query today = Query.query(Criteria.where("userId").is(userId)
			.and("type").is(type)
			.and("day").is(LocalDate.ofInstant(now, UserActivityDay.ACTIVITY_ZONE).toString()));
		return this.users.findById(userId)
			.flatMap(user -> this.mongo.upsert(today, new Update().setOnInsert("_id", Ids.newId())
				.setOnInsert("source", source)
				.setOnInsert("platform", platform)
				.setOnInsert("edition", user.edition())
				.setOnInsert("createdAt", now), ProductEvent.class))
			.then()
			.onErrorResume(error -> {
				// Includes a duplicate-key race between two upserts on the same day.
				log.warn("Could not record product event {}: {}", type, error.toString());
				return Mono.empty();
			});
	}

}
