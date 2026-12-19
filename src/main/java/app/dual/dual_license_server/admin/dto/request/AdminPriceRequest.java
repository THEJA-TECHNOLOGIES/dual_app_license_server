package app.dual.dual_license_server.admin.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import app.dual.dual_license_server.billing.BillingPeriod;

@Schema(description = "A new price: creates the Razorpay plan. Amount in minor units (paise, cents), per seat for Business plans.")
public record AdminPriceRequest(@Schema(example = "IN") @NotBlank @Pattern(regexp = "[A-Za-z]{2}", message = "must be a two-letter country code") String region,
		@NotNull BillingPeriod period,
		@Schema(example = "INR") @NotBlank @Pattern(regexp = "[A-Za-z]{3}", message = "must be a three-letter currency code") String currency,
		@Schema(example = "5000") @Min(1) long amount,
		@Schema(example = "Launch price") @NotBlank @Size(min = 5, max = 500) String reason,
		@Schema(example = "492039") @Size(max = 10) String totpCode) {

	@Override
	public String toString() {
		return "AdminPriceRequest[region=" + this.region + ", period=" + this.period + ", reason=" + this.reason + "]";
	}

}
