package app.dual.dual_license_server.admin.dto.response;

import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "A license issued to the user (the token's `jti`).")
public record AdminLicenseResponse(String jti, String deviceId, String planCode, Instant issuedAt, Instant expiresAt,
		@Schema(nullable = true) Instant revokedAt) {
}
