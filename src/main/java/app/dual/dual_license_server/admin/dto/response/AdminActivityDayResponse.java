package app.dual.dual_license_server.admin.dto.response;

import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;

import app.dual.dual_license_server.device.Device;

@Schema(description = "A day (IST) the user signed in or refreshed, with the first device platform and app version that day.")
public record AdminActivityDayResponse(@Schema(example = "2026-12-17") String day, @Schema(nullable = true) Device.Platform platform,
		@Schema(nullable = true) String appVersion, Instant firstSeenAt) {
}
