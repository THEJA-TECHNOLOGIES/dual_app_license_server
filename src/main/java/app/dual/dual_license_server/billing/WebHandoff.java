package app.dual.dual_license_server.billing;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * Lets a user signed in to the app open Manage subscription on the website without an email code. The id
 * is the SHA-256 of the code in the link; it works once, for 2 minutes (TTL index on {@code expiresAt}).
 */
@Document("web_handoffs")
public record WebHandoff(@Id String id, String userId,
		@Indexed(name = "expiresAt_ttl", expireAfter = "0s") Instant expiresAt) {
}
