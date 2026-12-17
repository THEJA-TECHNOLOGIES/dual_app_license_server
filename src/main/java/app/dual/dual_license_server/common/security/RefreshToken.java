package app.dual.dual_license_server.common.security;

import java.time.Instant;

import lombok.Builder;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * A refresh token, stored only as the SHA-256 hash of the value the app holds. Tokens of one
 * device's sign-in share a {@code familyId}; reusing a retired token revokes the whole family.
 * MongoDB deletes the document after {@code expiresAt} (TTL index).
 */
@Builder
@Document("refresh_tokens")
public record RefreshToken(@Id String id, String userId, String deviceId,
		@Indexed(name = "familyId") String familyId,
		@Indexed(name = "tokenHash_unique", unique = true) String tokenHash, Instant createdAt,
		@Indexed(name = "expiresAt_ttl", expireAfter = "0s") Instant expiresAt, Instant usedAt, Instant revokedAt) {
}
