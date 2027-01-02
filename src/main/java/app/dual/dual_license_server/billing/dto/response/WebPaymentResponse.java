package app.dual.dual_license_server.billing.dto.response;

import java.math.BigDecimal;
import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = "WebPayment", description = "The latest Razorpay payment for the current plan; amounts in rupees.")
public record WebPaymentResponse(@Schema(example = "personal_plus") String planCode, @Schema(example = "Plus") String planName,
		@Schema(example = "50") BigDecimal amount, Instant paidOn,
		@Schema(nullable = true, description = "Razorpay's method.", example = "upi") String method,
		@Schema(nullable = true, description = "Null when the plan won't renew.") BigDecimal nextAmount, @Schema(nullable = true) Instant nextOn) {
}
