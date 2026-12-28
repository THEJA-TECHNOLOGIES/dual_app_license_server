package app.dual.dual_license_server.business.dto.response;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

import app.dual.dual_license_server.business.BusinessMember;
import app.dual.dual_license_server.business.BusinessRole;

@Schema(name = "BusinessMember", description = "A member. For a Billing caller only `userId`, `name` and `businessRole` are set.")
public record MemberResponse(@Schema(example = "01936f3a-7b2c-7d4e-9f10-2a3b4c5d6e7f") String userId,
		@Schema(example = "Asha Rao") String name,
		@Schema(example = "asha@acme.example", nullable = true) String email,
		@Schema(example = "ADMIN", nullable = true) BusinessRole businessRole,
		@Schema(description = "Has a Dual App seat; without one only the console works.", example = "true", nullable = true) Boolean usesSeat,
		@Schema(example = "ACTIVE", nullable = true) BusinessMember.Status status,
		@Schema(description = "Active app devices (console sessions not counted).", example = "1", nullable = true) Long deviceCount,
		@Schema(description = "Last day (IST) the member signed in or refreshed.", example = "2026-12-17", nullable = true) String lastActiveDay,
		@Schema(description = "Roles in non-archived workspaces.", nullable = true) List<MemberWorkspaceRoleResponse> workspaceRoles) {
}
