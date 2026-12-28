package app.dual.dual_license_server.business.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

import app.dual.dual_license_server.business.WorkspaceRole;

@Schema(name = "InviteWorkspaceRole", description = "A workspace role the invited person gets on joining.")
public record InviteWorkspaceRoleResponse(@Schema(example = "01936f3a-7b2c-7d4e-9f10-2a3b4c5d6e7f") String workspaceId,
		@Schema(example = "Sunrise Bakery") String workspaceName, @Schema(example = "MANAGER") WorkspaceRole role) {
}
