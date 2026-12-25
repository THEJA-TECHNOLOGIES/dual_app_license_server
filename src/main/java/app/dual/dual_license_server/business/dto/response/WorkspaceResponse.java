package app.dual.dual_license_server.business.dto.response;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import io.swagger.v3.oas.annotations.media.Schema;

import app.dual.dual_license_server.linkedaccount.LinkedAccount;

@Schema(name = "Workspace", description = "A workspace with its usage.")
public record WorkspaceResponse(@Schema(example = "01936f3a-7b2c-7d4e-9f10-2a3b4c5d6e7f") String id,
		@Schema(example = "Sunrise Bakery") String name,
		@Schema(nullable = true) String notes,
		@Schema(example = "#F59E0B", nullable = true) String color,
		@Schema(description = "Linked account types that may be added.") Set<LinkedAccount.Type> allowedTypes,
		@Schema(description = "Live linked accounts and the per-workspace limit.") UsageResponse linkedAccounts,
		@Schema(description = "Members with a workspace role.", example = "4") long memberCount,
		List<WorkspaceManagerResponse> managers,
		@Schema(example = "2026-12-17T10:00:00Z") Instant createdAt,
		@Schema(description = "Set when archived (restorable for 30 days).", nullable = true) Instant archivedAt,
		@Schema(description = "Over the plan's workspace limit: it can be viewed and archived, but not changed or added to.", example = "false") boolean locked) {
}
