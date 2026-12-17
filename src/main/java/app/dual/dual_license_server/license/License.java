package app.dual.dual_license_server.license;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * Record of an issued license, for audit only (the app checks licenses offline and never asks the
 * server). {@code id} is the token's {@code jti}; removed 90 days after {@code expiresAt}.
 */
@Document("licenses")
public record License(@Id String id, @Indexed(name = "userId") String userId, String deviceId, String planCode,
		Instant issuedAt, @Indexed(name = "expiresAt_ttl", expireAfter = "90d") Instant expiresAt, Instant revokedAt) {
}
