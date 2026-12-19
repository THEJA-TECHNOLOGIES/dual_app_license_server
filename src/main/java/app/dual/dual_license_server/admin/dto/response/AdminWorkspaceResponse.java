package app.dual.dual_license_server.admin.dto.response;

import java.time.Instant;
import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "A workspace of a Business. `linkedAccounts` (identifiers masked) only for OWNER and SUPPORT; null otherwise.")
public record AdminWorkspaceResponse(String id, String name, Instant createdAt, @Schema(nullable = true) Instant archivedAt,
		long linkedAccountCount, @Schema(nullable = true) List<AdminLinkedAccountResponse> linkedAccounts) {
}
