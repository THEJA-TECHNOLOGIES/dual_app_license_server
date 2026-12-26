package app.dual.dual_license_server.user;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * Lets the website delete an account after its emailed code was checked. The id is the SHA-256 of
 * the value given to the website; it works once, for 10 minutes (TTL index on {@code expiresAt}).
 */
@Document("account_deletion_tokens")
public record AccountDeletionToken(@Id String id, String userId,
		@Indexed(name = "expiresAt_ttl", expireAfter = "0s") Instant expiresAt) {
}
