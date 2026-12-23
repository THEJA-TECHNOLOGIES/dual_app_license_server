package app.dual.dual_license_server.license.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

/** A plan's limits, as in the license's {@code lim} claim. -1 means unlimited. */
@Schema(name = "Limits", description = "What the plan allows. -1 means unlimited.")
public record LimitsResponse(@Schema(example = "2") int linkedAccounts, @Schema(example = "1") int devices,
		@Schema(example = "true") boolean desktop, @Schema(example = "true") boolean sync,
		@Schema(example = "false") boolean loginSync, @Schema(example = "false") boolean appLock) {
}
