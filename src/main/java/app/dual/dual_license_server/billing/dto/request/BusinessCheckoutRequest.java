package app.dual.dual_license_server.billing.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import app.dual.dual_license_server.billing.BillingPeriod;

@Schema(name = "BusinessCheckout", description = "A Business plan and seats to buy; the price is per seat.")
public record BusinessCheckoutRequest(
		@Schema(example = "business-plus") @NotBlank @Pattern(regexp = "business-plus|business-pro", message = "must be business-plus or business-pro") String planCode,
		@NotNull BillingPeriod period, @Schema(example = "10") @Min(1) @Max(10000) int seats) {
}
