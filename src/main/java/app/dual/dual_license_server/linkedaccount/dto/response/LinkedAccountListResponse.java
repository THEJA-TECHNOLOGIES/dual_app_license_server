package app.dual.dual_license_server.linkedaccount.dto.response;

import java.time.Instant;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = "LinkedAccountList", description = "The full live list, or the changes since `since` (tombstones included).")
public record LinkedAccountListResponse(List<LinkedAccountResponse> items,
		@Schema(description = "Send as `since` on the next sync.", example = "2026-12-17T10:00:00Z") Instant serverTime,
		@Schema(description = "True when `items` is the whole live list (no `since`, `since` older than 90 days, or for a Business member whose workspace access changed after `since`): replace the local list. False: apply `items` as changes.", example = "false") boolean full,
		@Schema(description = "Business members only: the workspaces they can use (absent for Personal users).", nullable = true) @JsonInclude(JsonInclude.Include.NON_NULL) List<SyncWorkspaceResponse> workspaces,
		@Schema(description = "Business members only: every locked linked account in their workspaces, the whole current set on every sync, also when `full` is false (absent for Personal users).", nullable = true) @JsonInclude(JsonInclude.Include.NON_NULL) List<String> lockedLinkedAccountIds) {
}
