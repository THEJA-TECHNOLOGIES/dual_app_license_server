package app.dual.dual_license_server.admin.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

@Schema(description = "Links a Razorpay plan made in the Razorpay dashboard; its period, currency and amount are read from Razorpay.")
public record AdminLinkPriceRequest(@Schema(example = "plan_NB2kLz7S4qL9xA") @NotBlank @Size(max = 64) String razorpayPlanId,
		@Schema(example = "IN") @NotBlank @Pattern(regexp = "[A-Za-z]{2}", message = "must be a two-letter country code") String region,
		@Schema(example = "Existing dashboard plan") @NotBlank @Size(min = 5, max = 500) String reason,
		@Schema(example = "492039") @Size(max = 10) String totpCode) {

	@Override
	public String toString() {
		return "AdminLinkPriceRequest[razorpayPlanId=" + this.razorpayPlanId + ", region=" + this.region + ", reason="
				+ this.reason + "]";
	}

}
