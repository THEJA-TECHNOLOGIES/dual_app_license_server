package app.dual.dual_license_server.admin.dto.response;

import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;

import app.dual.dual_license_server.billing.Refund;

@Schema(description = "A refund of a payment; amount in minor units. PENDING until Razorpay confirms it.")
public record AdminRefundResponse(String id, String paymentId, String razorpayRefundId, long amount, String currency,
		Refund.Status status, String reason,
		@Schema(description = "Null when it was made in the Razorpay dashboard.", nullable = true) String staffId, Instant createdAt,
		@Schema(nullable = true) Instant processedAt) {
}
