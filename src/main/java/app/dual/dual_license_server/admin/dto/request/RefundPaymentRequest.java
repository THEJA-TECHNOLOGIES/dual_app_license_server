package app.dual.dual_license_server.admin.dto.request;

import java.math.BigDecimal;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

@Schema(description = "A refund, with a reason and a step-up code.")
public record RefundPaymentRequest(
		@Schema(description = "Whole rupees; missing = whatever is left of the payment.", example = "500", nullable = true) @Positive @Digits(integer = 9, fraction = 0) BigDecimal amount,
		@Schema(example = "Charged twice") @NotBlank @Size(min = 5, max = 500) String reason,
		@Schema(description = "A current authenticator code, or the emailed step-up code for staff without an authenticator.", example = "492039") @Size(max = 10) String totpCode) {

	@Override
	public String toString() {
		return "RefundPaymentRequest[amount=" + this.amount + "]";
	}

}
