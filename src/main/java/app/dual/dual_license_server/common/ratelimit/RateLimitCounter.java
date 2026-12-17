package app.dual.dual_license_server.common.ratelimit;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * One fixed-window counter: {@code id} is {@code <key>:<windowStartMillis>}. MongoDB deletes it
 * when the window ends (TTL index on {@code expiresAt}).
 */
@Document("rate_limits")
public record RateLimitCounter(@Id String id, long count,
		@Indexed(name = "expiresAt_ttl", expireAfter = "0s") Instant expiresAt) {
}
