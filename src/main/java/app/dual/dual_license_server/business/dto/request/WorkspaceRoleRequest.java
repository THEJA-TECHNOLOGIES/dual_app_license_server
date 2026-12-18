package app.dual.dual_license_server.business.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

import app.dual.dual_license_server.business.WorkspaceRole;

@Schema(name = "WorkspaceRoleChange", description = "The member's role in this workspace.")
public record WorkspaceRoleRequest(@Schema(example = "MEMBER") @NotNull WorkspaceRole role) {
}
