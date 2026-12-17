package app.dual.dual_license_server.linkedaccount.dto.response;

import java.time.Instant;
import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = "LinkedAccountList", description = "The full live list, or the changes since `since` (tombstones included).")
public record LinkedAccountListResponse(List<LinkedAccountResponse> items,
		@Schema(description = "Send as `since` on the next sync.", example = "2026-12-17T10:00:00Z") Instant serverTime,
		@Schema(description = "True when `items` is the whole live list (no `since`, or `since` older than 90 days): replace the local list. False: apply `items` as changes.", example = "false") boolean full) {
}
