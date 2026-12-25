package app.dual.dual_license_server.admin.dto.response;

import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;

import app.dual.dual_license_server.admin.Staff;
import app.dual.dual_license_server.admin.StaffRole;

@Schema(description = "A staff member.")
public record StaffResponse(String id, String name, String email, StaffRole role, Staff.Status status,
		@Schema(nullable = true) String invitedBy, Instant createdAt, @Schema(nullable = true) Instant lastActiveAt,
		@Schema(description = "Whether they have an authenticator (two-step sign-in).") boolean totpEnabled) {
}
