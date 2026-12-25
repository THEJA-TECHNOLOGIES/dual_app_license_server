package app.dual.dual_license_server.linkedaccount.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = "SyncWorkspace", description = "A workspace whose linked accounts the Business member can use.")
public record SyncWorkspaceResponse(@Schema(example = "01936f3a-7b2c-7d4e-9f10-2a3b4c5d6e7f") String id,
		@Schema(example = "Sunrise Bakery") String name,
		@Schema(example = "#F59E0B", nullable = true) String color,
		@Schema(description = "MANAGER or MEMBER (workspace role), or OWNER or ADMIN (through the Business role).", example = "MEMBER") String myRole,
		@Schema(description = "Live linked accounts in the workspace.", example = "3") long linkedAccountCount,
		@Schema(description = "Over the plan's workspace limit: show it, but don't open it.", example = "false") boolean locked) {
}
