package app.dual.dual_license_server.billing.dto.response;

import java.time.Instant;
import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

import app.dual.dual_license_server.billing.BillingPeriod;
import app.dual.dual_license_server.billing.Subscription;
import app.dual.dual_license_server.business.Business;

@Schema(name = "BusinessBilling", description = "The Business's plan, seats and subscription, with its latest payments (newest first, at most 24).")
public record BusinessBillingResponse(@Schema(example = "business-plus") String planCode, @Schema(example = "10") int seats,
		Business.Status businessStatus, @Schema(nullable = true) BillingPeriod period,
		@Schema(nullable = true) Subscription.Status status, @Schema(nullable = true) Instant currentPeriodEnd,
		boolean cancelAtPeriodEnd, List<PaymentResponse> payments,
		@Schema(example = "accounts@acme.example", nullable = true) String billingEmail,
		@Schema(example = "29ABCDE1234F1Z5", nullable = true) String gstin,
		@Schema(description = "Razorpay's page to update the payment method, while the subscription is ACTIVE or PENDING.", nullable = true) String updatePaymentUrl) {
}
