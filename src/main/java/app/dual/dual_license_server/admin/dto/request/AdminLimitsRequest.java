package app.dual.dual_license_server.admin.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(description = "Limit overrides for one Business: null clears an override (the plan's value applies), -1 is unlimited.")
public record AdminLimitsRequest(@Schema(example = "10", nullable = true) @Min(-1) Integer maxWorkspaces,
		@Schema(example = "-1", nullable = true) @Min(-1) Integer maxLinkedAccountsPerWorkspace,
		@Schema(example = "Pilot agreement, 3 months") @NotBlank @Size(min = 5, max = 500) String reason) {
}
