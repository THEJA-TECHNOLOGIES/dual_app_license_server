package app.dual.dual_license_server.business.dto.response;

import java.time.Instant;
import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

import app.dual.dual_license_server.business.BusinessMember;
import app.dual.dual_license_server.business.BusinessRole;

@Schema(name = "MemberDetail", description = "One member for admins: profile, workspace roles, app devices and the device limit that applies.")
public record MemberDetailResponse(@Schema(example = "01936f3a-7b2c-7d4e-9f10-2a3b4c5d6e7f") String userId,
		@Schema(example = "Asha Rao") String name,
		@Schema(example = "asha@acme.example") String email,
		@Schema(example = "ACTIVE") BusinessMember.Status status,
		@Schema(example = "ADMIN", nullable = true) BusinessRole businessRole,
		@Schema(description = "Has a Dual App seat; without one only the console works.", example = "true") boolean usesSeat,
		@Schema(example = "2026-12-01T10:00:00Z") Instant joinedAt,
		@Schema(description = "Last day (IST) the member signed in or refreshed.", example = "2026-12-17", nullable = true) String lastActiveDay,
		@Schema(description = "Roles in non-archived workspaces.") List<MemberWorkspaceRoleResponse> workspaceRoles,
		List<MemberDeviceResponse> devices,
		@Schema(description = "App devices allowed: the plan's, or the policy's if smaller; -1 = unlimited.", example = "2") int deviceLimit) {
}
