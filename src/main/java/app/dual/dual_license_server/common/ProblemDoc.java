package app.dual.dual_license_server.common;

import java.time.Instant;
import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

import app.dual.dual_license_server.device.Device.Platform;

/**
 * Documentation-only shape of the RFC 9457 problem details every error returns. At runtime the
 * body is a {@code ProblemDetail}; this record exists so the OpenAPI document can describe it.
 */
@Schema(name = "Problem", description = "RFC 9457 problem details. `type` identifies the case; extra fields appear only for `/problems/device-limit`.")
public record ProblemDoc(
		@Schema(description = "Problem type URI; `about:blank` for generic 400/401 errors.", example = "/problems/device-limit") String type,
		@Schema(description = "Short summary of the problem type.", example = "Device limit reached") String title,
		@Schema(description = "HTTP status.", example = "409") int status,
		@Schema(description = "Human-readable explanation of this occurrence.", example = "Your plan allows 1 device(s). Remove one to sign in here.") String detail,
		@Schema(description = "Request path.", example = "/v1/auth/oauth/google") String instance,
		@Schema(description = "`/problems/device-limit` only: devices the plan allows.", example = "1", nullable = true) Integer maxDevices,
		@Schema(description = "`/problems/device-limit` only: the user's active devices, to pick one to remove.", nullable = true) List<DeviceSummaryDoc> devices,
		@Schema(description = "`/problems/device-limit` only: single-use value (5 minutes) for `POST /v1/auth/complete`.", example = "q3V1c2Vyc2lnbmlu...", nullable = true) String pendingSignIn) {

	@Schema(name = "DeviceSummary", description = "A device listed in a device-limit problem.")
	public record DeviceSummaryDoc(@Schema(example = "01936f3a-7b2c-7d4e-9f10-2a3b4c5d6e7f") String id,
			@Schema(example = "ANDROID") Platform platform, @Schema(example = "Pixel 9", nullable = true) String model,
			@Schema(example = "2026-12-16T09:30:00Z", nullable = true) Instant lastSeenAt) {
	}

}
