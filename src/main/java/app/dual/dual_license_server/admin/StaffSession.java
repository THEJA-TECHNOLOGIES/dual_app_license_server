package app.dual.dual_license_server.admin;

import java.time.Instant;

import lombok.Builder;
import lombok.With;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * A staff sign-in: 8 hours from {@code createdAt}, ended earlier by 30 minutes without a refresh,
 * logout or the staff member being disabled. Only the SHA-256 of the refresh token is stored;
 * rotation replaces it. Removed by the TTL index on {@code expiresAt}.
 */
@With
@Builder
@Document("staff_sessions")
public record StaffSession(@Id String id, @Indexed(name = "staffId") String staffId,
		@Indexed(name = "refreshTokenHash_unique", unique = true) String refreshTokenHash, Instant createdAt,
		Instant lastUsedAt, @Indexed(name = "expiresAt_ttl", expireAfter = "0s") Instant expiresAt, String ip,
		Instant revokedAt) {
}
