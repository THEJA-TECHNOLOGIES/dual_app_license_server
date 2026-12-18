package app.dual.dual_license_server.business.dto.response;

import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;

import app.dual.dual_license_server.device.Device;

@Schema(name = "MemberDevice", description = "A member's Dual App device. A wiped device that has not received the wipe yet is listed with `wipeRequestedAt` and no `wipeDeliveredAt`.")
public record MemberDeviceResponse(@Schema(example = "01936f3a-7b2c-7d4e-9f10-2a3b4c5d6e7f") String id,
		@Schema(example = "ANDROID") Device.Platform platform,
		@Schema(example = "Pixel 8", nullable = true) String model,
		@Schema(example = "15", nullable = true) String osVersion,
		@Schema(example = "1.4.0", nullable = true) String appVersion,
		@Schema(example = "2026-12-17T10:00:00Z", nullable = true) Instant lastSeenAt,
		@Schema(description = "Set when an admin wiped the device.", nullable = true) Instant wipeRequestedAt,
		@Schema(description = "Set when the device received the wipe.", nullable = true) Instant wipeDeliveredAt) {
}
