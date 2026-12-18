package app.dual.dual_license_server.business.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = "WorkspaceManager", description = "A MANAGER of the workspace.")
public record WorkspaceManagerResponse(@Schema(example = "01936f3a-7b2c-7d4e-9f10-2a3b4c5d6e7f") String userId,
		@Schema(example = "Asha Rao") String name) {
}
