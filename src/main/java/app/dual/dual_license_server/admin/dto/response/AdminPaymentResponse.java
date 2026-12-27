package app.dual.dual_license_server.admin.dto.response;

import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;

import app.dual.dual_license_server.billing.Payment;

@Schema(description = "A Razorpay charge. Amounts in minor units (paise).")
public record AdminPaymentResponse(String id, BillingOwnerResponse owner, String subscriptionId, Instant paidAt, long amount,
		@Schema(description = "Refunded so far, refunds still running included, failed ones not.") long refundedAmount,
		@Schema(example = "INR") String currency, @Schema(example = "captured") String status,
		@Schema(nullable = true, example = "upi") String method, String razorpayPaymentId,
		@Schema(nullable = true) String razorpayInvoiceId,
		@Schema(description = "The Razorpay invoice page; null when there is none (yet).", nullable = true) String invoiceUrl,
		@Schema(description = "SEAT_TOPUP: extra seats for the rest of a paid period; refunding it never ends the plan.", example = "SUBSCRIPTION") Payment.Kind kind) {
}
