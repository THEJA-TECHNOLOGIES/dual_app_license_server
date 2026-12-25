package app.dual.dual_license_server.business.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = "BusinessLimits", description = "What the Business's plan allows. -1 means unlimited.")
public record BusinessLimitsResponse(@Schema(example = "1") int devices, @Schema(example = "2") int workspaces,
		@Schema(example = "5") int linkedAccountsPerWorkspace, @Schema(example = "true") boolean desktop,
		@Schema(example = "true") boolean sync, @Schema(example = "false") boolean loginSync,
		@Schema(example = "false") boolean appLock) {
}
