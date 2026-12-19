package app.dual.dual_license_server.billing.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import app.dual.dual_license_server.billing.BillingPeriod;

@Schema(name = "Checkout", description = "A Personal plan to buy on desktop or the web.")
public record CheckoutRequest(@Schema(example = "plus") @NotBlank @Pattern(regexp = "plus|pro", message = "must be plus or pro") String planCode,
		@NotNull BillingPeriod period,
		@Schema(description = "Two-letter country code; without its own price the US price is used.", example = "IN", nullable = true) @Size(max = 8) String region) {
}
