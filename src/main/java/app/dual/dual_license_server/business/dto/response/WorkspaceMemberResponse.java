package app.dual.dual_license_server.business.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

import app.dual.dual_license_server.business.BusinessRole;
import app.dual.dual_license_server.business.WorkspaceRole;

@Schema(name = "WorkspaceMember", description = "Someone with access to the workspace: a workspace role, or an Owner or Admin through their Business role.")
public record WorkspaceMemberResponse(@Schema(example = "01936f3a-7b2c-7d4e-9f10-2a3b4c5d6e7f") String userId,
		@Schema(example = "Asha Rao") String name,
		@Schema(example = "asha@acme.example") String email,
		@Schema(example = "MEMBER", nullable = true) WorkspaceRole role,
		@Schema(example = "ADMIN", nullable = true) BusinessRole businessRole,
		@Schema(description = "True for Owners and Admins: they have access through their Business role.", example = "false") boolean throughBusinessRole) {
}
