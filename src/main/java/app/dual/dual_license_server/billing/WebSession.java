package app.dual.dual_license_server.billing;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * A signed-in visit to the website's Manage subscription page. It opens only that page's endpoints and is
 * never a device or an access token. The id is the SHA-256 of the token given out; it ends 30 minutes
 * after sign-in, used or not (TTL index on {@code expiresAt}).
 */
@Document("web_sessions")
public record WebSession(@Id String id, String userId,
		@Indexed(name = "expiresAt_ttl", expireAfter = "0s") Instant expiresAt) {
}
