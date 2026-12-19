package app.dual.dual_license_server.billing.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import app.dual.dual_license_server.billing.BillingPeriod;

@Schema(name = "ChangePlan", description = "The plan and period to move to: an upgrade applies now, a downgrade at the end of the paid period.")
public record ChangePlanRequest(
		@Schema(example = "pro") @NotBlank @Pattern(regexp = "plus|pro|business-plus|business-pro", message = "must be a paid plan") String planCode,
		@NotNull BillingPeriod period) {
}
