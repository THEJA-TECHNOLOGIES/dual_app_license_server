package app.dual.dual_license_server.business.dto.response;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = "Workspaces", description = "Workspaces the caller manages, and the Business's workspace usage (non-archived ones count).")
public record WorkspacesResponse(List<WorkspaceResponse> workspaces, UsageResponse usage) {
}
