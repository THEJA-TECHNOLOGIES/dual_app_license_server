package app.dual.dual_license_server.business.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = "BusinessLimits", description = "What the Business's plan allows. -1 means unlimited.")
public record BusinessLimitsResponse(@Schema(example = "1") int devices, @Schema(example = "2") int workspaces,
		@Schema(example = "5") int linkedAccountsPerWorkspace, @Schema(example = "true") boolean desktop,
		@Schema(example = "true") boolean sync, @Schema(example = "false") boolean loginSync,
		@Schema(example = "false") boolean appLock,
		@Schema(description = "The fewest seats a paid plan can have; the seats of a free plan. 0 when the plan sets none.", example = "3") int includedSeats) {
}
