package app.dual.dual_license_server.common.ratelimit;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

import lombok.RequiredArgsConstructor;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.common.exception.ApiException;
import app.dual.dual_license_server.common.exception.ErrorCode;

/**
 * Fixed-window counters in the {@code rate_limits} collection (one {@link RateLimitCounter} per
 * key and window, removed by its TTL index). Replaces Redis.
 */
@Component
@RequiredArgsConstructor
public class RateLimiter {

	private final ReactiveMongoTemplate mongo;

	private final Clock clock;

	/**
	 * Counts one hit for {@code key} in the current window. Completes empty while the count is
	 * within {@code limit}; errors with {@link ErrorCode#RATE_LIMITED} and a {@code Retry-After}
	 * header (seconds until the window ends) once it is over.
	 */
	public Mono<Void> check(String key, int limit, Duration window) {
		Instant now = this.clock.instant();
		long windowMillis = window.toMillis();
		long windowStart = now.toEpochMilli() - Math.floorMod(now.toEpochMilli(), windowMillis);
		Instant windowEnd = Instant.ofEpochMilli(windowStart + windowMillis);

		Query query = Query.query(Criteria.where("_id").is(key + ":" + windowStart));
		Update update = new Update().inc("count", 1).setOnInsert("expiresAt", windowEnd);
		FindAndModifyOptions options = FindAndModifyOptions.options().upsert(true).returnNew(true);

		return this.mongo.findAndModify(query, update, options, RateLimitCounter.class).flatMap(counter -> {
			if (counter.count() > limit) {
				long retryAfter = Math.max(1, Duration.between(now, windowEnd).toSeconds());
				return Mono.error(new ApiException(ErrorCode.RATE_LIMITED).withHeader(HttpHeaders.RETRY_AFTER,
						Long.toString(retryAfter)));
			}
			return Mono.empty();
		});
	}

	/** Takes back one hit counted by {@link #check} in the current window. */
	public Mono<Void> giveBack(String key, Duration window) {
		long now = this.clock.instant().toEpochMilli();
		long windowStart = now - Math.floorMod(now, window.toMillis());
		return this.mongo.updateFirst(Query.query(Criteria.where("_id").is(key + ":" + windowStart)), new Update().inc("count", -1),
				RateLimitCounter.class).then();
	}

}
