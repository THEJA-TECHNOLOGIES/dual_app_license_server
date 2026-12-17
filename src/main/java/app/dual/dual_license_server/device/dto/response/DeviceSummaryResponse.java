package app.dual.dual_license_server.device.dto.response;

import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;

import app.dual.dual_license_server.device.Device.Platform;

/** What the app needs to show a device in the "remove one" list of a device-limit problem. */
@Schema(name = "DeviceSummary", description = "A device listed in a device-limit problem.")
public record DeviceSummaryResponse(@Schema(example = "01936f3a-7b2c-7d4e-9f10-2a3b4c5d6e7f") String id,
		@Schema(example = "ANDROID") Platform platform, @Schema(example = "Pixel 9", nullable = true) String model,
		@Schema(example = "2026-12-16T09:30:00Z", nullable = true) Instant lastSeenAt) {
}
