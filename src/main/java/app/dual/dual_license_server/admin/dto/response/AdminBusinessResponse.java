package app.dual.dual_license_server.admin.dto.response;

import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;

import app.dual.dual_license_server.business.Business;
import app.dual.dual_license_server.business.dto.response.SeatsResponse;

@Schema(description = "A Business in the Theja Admin list.")
public record AdminBusinessResponse(String id, String name,
		@Schema(description = "The Owner's email, or the pending Owner invite's email masked.", example = "o***@acme.example", nullable = true) String ownerEmail,
		@Schema(description = "Whether the Owner has joined.") boolean ownerJoined, String planCode, SeatsResponse seats,
		@Schema(description = "Workspaces not archived.") long workspaces, @Schema(description = "Workspace linked accounts not deleted.") long linkedAccounts,
		Business.Status status, Instant createdAt,
		@Schema(description = "When the Owner asked for deletion.", nullable = true) Instant deletionRequestedAt,
		@Schema(description = "When Theja deleted it (status DELETED).", nullable = true) Instant deletedAt) {
}
