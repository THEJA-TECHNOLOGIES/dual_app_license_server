package app.dual.dual_license_server.admin.dto.response;

import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;

import app.dual.dual_license_server.user.User;

@Schema(description = "A Dual App user as staff see them. `activeDevices` counts signed-in Dual App devices (not console sessions); `linkedAccounts` counts the user's own live linked accounts.")
public record AdminUserResponse(String id, @Schema(nullable = true) String email, @Schema(nullable = true) String displayName,
		User.Edition edition, @Schema(nullable = true) String businessId, @Schema(nullable = true) String businessName,
		String planCode, User.Status status, long activeDevices, long linkedAccounts, Instant createdAt,
		@Schema(nullable = true) Instant lastSignInAt) {
}
