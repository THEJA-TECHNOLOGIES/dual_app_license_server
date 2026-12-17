package app.dual.dual_license_server.device.dto.response;

import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;

import app.dual.dual_license_server.device.Device.Platform;

/** {@code current} marks the device making the request. */
@Schema(name = "Device", description = "An active device of the user.")
public record DeviceResponse(@Schema(example = "01936f3a-7b2c-7d4e-9f10-2a3b4c5d6e7f") String id,
		@Schema(example = "ANDROID") Platform platform, @Schema(example = "Pixel 9", nullable = true) String model,
		@Schema(example = "3.0.0", nullable = true) String appVersion,
		@Schema(example = "15", nullable = true) String osVersion,
		@Schema(example = "2026-12-01T08:00:00Z") Instant createdAt,
		@Schema(example = "2026-12-16T09:30:00Z", nullable = true) Instant lastSeenAt,
		@Schema(description = "True for the device making this request.", example = "true") boolean current) {
}
