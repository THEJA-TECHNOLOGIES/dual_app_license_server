package app.dual.dual_license_server.common.ratelimit;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;

import org.bson.Document;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/**
 * Fixed-window counters in the {@code rate_limits} collection (one document per key and
 * window, removed by the TTL index on {@code expiresAt}). Replaces Redis.
 */
@Component
public class RateLimiter {

	static final String COLLECTION = "rate_limits";

	private final ReactiveMongoTemplate mongo;

	private final Clock clock;

	public RateLimiter(ReactiveMongoTemplate mongo, Clock clock) {
		this.mongo = mongo;
		this.clock = clock;
	}

	/**
	 * Counts one hit for {@code key} in the current window. Completes empty while the count
	 * is within {@code limit}; errors with {@link RateLimitedException} once it is over.
	 */
	public Mono<Void> check(String key, int limit, Duration window) {
		Instant now = this.clock.instant();
		long windowMillis = window.toMillis();
		long windowStart = now.toEpochMilli() - Math.floorMod(now.toEpochMilli(), windowMillis);
		Instant windowEnd = Instant.ofEpochMilli(windowStart + windowMillis);

		Query query = Query.query(Criteria.where("_id").is(key + ":" + windowStart));
		Update update = new Update().inc("count", 1).setOnInsert("expiresAt", Date.from(windowEnd));
		FindAndModifyOptions options = FindAndModifyOptions.options().upsert(true).returnNew(true);

		return this.mongo.findAndModify(query, update, options, Document.class, COLLECTION).flatMap(counter -> {
			long count = counter.get("count", Number.class).longValue();
			if (count > limit) {
				return Mono.error(new RateLimitedException(Duration.between(now, windowEnd)));
			}
			return Mono.empty();
		});
	}

}
