package app.dual.dual_license_server.business.dto.response;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = "BusinessStats", description = "Dashboard numbers, computed live. Days are IST (Asia/Kolkata), as recorded in user activity.")
public record BusinessStatsResponse(Seats seats, @Schema(description = "Non-archived workspaces and the limit (-1 = unlimited).") UsageResponse workspaces,
		LinkedAccounts linkedAccounts, ActiveMembers activeMembers,
		@Schema(description = "Signed-in Dual App devices of all members (console sessions not counted).", example = "12") long devicesSignedIn,
		@Schema(description = "Members active per day, the last 30 days, oldest first.") List<Day> activePerDay,
		@Schema(description = "Non-archived workspaces.") List<WorkspaceUsage> perWorkspace) {

	@Schema(name = "BusinessStatsSeats")
	public record Seats(@Schema(example = "8") int used, @Schema(example = "10") int bought, @Schema(example = "1") int pendingInvites) {
	}

	@Schema(name = "BusinessStatsLinkedAccounts")
	public record LinkedAccounts(@Schema(example = "40") long total, @Schema(example = "6") long addedLast30Days) {
	}

	@Schema(name = "BusinessStatsActiveMembers")
	public record ActiveMembers(@Schema(example = "5") long today, @Schema(example = "8") long last7Days) {
	}

	@Schema(name = "BusinessStatsDay")
	public record Day(@Schema(example = "2026-12-17") String date, @Schema(example = "5") long count) {
	}

	@Schema(name = "BusinessStatsWorkspace")
	public record WorkspaceUsage(@Schema(example = "01936f3a-7b2c-7d4e-9f10-2a3b4c5d6e7f") String workspaceId,
			@Schema(example = "Bakery") String name, @Schema(example = "4") long linkedAccounts,
			@Schema(description = "-1 = unlimited.", example = "10") int limit,
			@Schema(description = "Over the plan's workspace limit.", example = "false") boolean locked) {
	}

}
