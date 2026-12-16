package app.dual.dual_license_server.device;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import app.dual.dual_license_server.device.Device.Platform;

/** What the app reports about itself when it signs in. */
public record DeviceInfo(@NotBlank @Size(max = 64) String installId, @NotNull Platform platform,
		@Size(max = 100) String model, @Size(max = 32) String appVersion) {
}
