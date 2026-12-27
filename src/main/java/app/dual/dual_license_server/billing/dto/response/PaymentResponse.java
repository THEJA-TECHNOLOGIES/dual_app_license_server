package app.dual.dual_license_server.billing.dto.response;

import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;

import app.dual.dual_license_server.billing.Payment;

@Schema(name = "Payment", description = "A charge; amount in minor units.")
public record PaymentResponse(@Schema(description = "For a refund request.") String id, Instant paidAt, @Schema(example = "50000") long amount, @Schema(example = "INR") String currency,
		@Schema(example = "captured") String status, @Schema(example = "inv_00000000000001", nullable = true) String razorpayInvoiceId,
		@Schema(description = "The invoice page; null when there is none (yet).", nullable = true) String invoiceUrl,
		@Schema(description = "SEAT_TOPUP: extra seats for the rest of a paid period.", example = "SUBSCRIPTION") Payment.Kind kind) {
}
