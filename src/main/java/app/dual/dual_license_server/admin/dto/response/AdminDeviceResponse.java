package app.dual.dual_license_server.admin.dto.response;

import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;

import app.dual.dual_license_server.device.Device;

@Schema(description = "A device of a user, signed out (`revokedAt`) or not, with its remote-wipe state.")
public record AdminDeviceResponse(String id, String installId, Device.Platform platform, @Schema(nullable = true) String model,
		@Schema(nullable = true) String appVersion, @Schema(nullable = true) String osVersion, Instant createdAt,
		@Schema(nullable = true) Instant lastSeenAt, @Schema(nullable = true) Instant revokedAt,
		@Schema(nullable = true) Instant wipeRequestedAt, @Schema(nullable = true) Instant wipeDeliveredAt) {
}
