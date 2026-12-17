package app.dual.dual_license_server.device;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import app.dual.dual_license_server.device.Device.Platform;

/** What the app reports about itself when it signs in. */
@Schema(description = "What the app reports about itself when it signs in. The same `installId` signing in again reuses its device.")
public record DeviceInfo(
		@Schema(description = "Random id the app generates once per install and keeps.", example = "5f0c2a7e-91d4-4b8a-a3e2-7c6d1b9f0e45") @NotBlank @Size(max = 64) String installId,
		@Schema(example = "ANDROID") @NotNull Platform platform,
		@Schema(example = "Pixel 9", nullable = true) @Size(max = 100) String model,
		@Schema(example = "3.0.0", nullable = true) @Size(max = 32) String appVersion,
		@Schema(description = "Operating system version.", example = "15", nullable = true) @Size(max = 32) String osVersion) {
}
