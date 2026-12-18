package app.dual.dual_license_server.business.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import app.dual.dual_license_server.business.WorkspaceRole;

@Schema(name = "WorkspaceGrant", description = "A role in one workspace.")
public record WorkspaceGrantRequest(@Schema(example = "01936f3a-7b2c-7d4e-9f10-2a3b4c5d6e7f") @NotBlank String workspaceId,
		@Schema(example = "MANAGER") @NotNull WorkspaceRole role) {
}
