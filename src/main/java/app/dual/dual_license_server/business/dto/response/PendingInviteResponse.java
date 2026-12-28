package app.dual.dual_license_server.business.dto.response;

import java.time.Instant;
import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

import app.dual.dual_license_server.business.BusinessRole;

@Schema(name = "PendingInvite", description = "An invite not yet used or expired.")
public record PendingInviteResponse(@Schema(example = "01936f3a-7b2c-7d4e-9f10-2a3b4c5d6e7f") String id,
		@Schema(example = "ravi@acme.example") String email,
		@Schema(example = "BILLING", nullable = true) BusinessRole businessRole,
		@Schema(example = "2026-12-17T10:00:00Z") Instant sentAt, @Schema(example = "2026-12-24T10:00:00Z") Instant expiresAt,
		@Schema(description = "Workspace roles given on joining; archived workspaces are left out.") List<InviteWorkspaceRoleResponse> workspaceRoles) {
}
