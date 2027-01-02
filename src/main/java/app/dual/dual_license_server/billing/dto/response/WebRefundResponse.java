package app.dual.dual_license_server.billing.dto.response;

import java.math.BigDecimal;
import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = "WebRefund", description = "The user's automatic refund; amount in rupees.")
public record WebRefundResponse(Status status, @Schema(example = "50") BigDecimal amount, @Schema(example = "Plus") String planName,
		@Schema(description = "When the refunded payment was made.") Instant paidOn, Instant requestedOn,
		@Schema(nullable = true, description = "When it was paid out or failed.") Instant finishedOn,
		@Schema(nullable = true, description = "Razorpay's method of the payment.", example = "upi") String refundTo,
		@Schema(description = "Razorpay's refund id; several are separated by commas.", example = "rfnd_00000000000001") String refundId) {

	public enum Status {
		PROCESSING, REFUNDED, FAILED
	}

}
