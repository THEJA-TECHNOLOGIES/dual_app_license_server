package app.dual.dual_license_server.billing.dto.response;

import java.math.BigDecimal;
import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;

import app.dual.dual_license_server.billing.BillingPeriod;
import app.dual.dual_license_server.billing.Subscription;

@Schema(name = "WebSubscription", description = "What the website's Manage subscription page shows.")
public record WebSubscriptionResponse(@Schema(example = "asha@example.com") String email, @Schema(example = "Asha") String name,
		@Schema(example = "personal_plus") String planCode, @Schema(example = "Plus") String planName, Status status,
		@Schema(nullable = true, description = "Who takes the payment; null on Free.") Subscription.Source source,
		@Schema(nullable = true, description = "Store of a RevenueCat subscription.", example = "APP_STORE") String store,
		@Schema(nullable = true, description = "Where a store subscription is managed.") String managementUrl,
		@Schema(nullable = true) BillingPeriod period,
		@Schema(nullable = true, description = "Rupees per month; null when not paid monthly in INR through Razorpay.", example = "149") BigDecimal monthlyAmount,
		@Schema(nullable = true, description = "Null when it won't renew.") Instant renewsOn,
		@Schema(nullable = true, description = "When the plan ends; null while it renews.") Instant endsOn,
		@Schema(nullable = true, description = "The user's first Razorpay payment; the 7 days for a refund count from it.") Instant firstPaidOn,
		@Schema(nullable = true, description = "Razorpay's method of the latest payment.", example = "upi") String paymentMethod,
		@Schema(example = "3") long accountsUsed, @Schema(nullable = true, description = "Null means unlimited.") Integer accountsLimit,
		@Schema(nullable = true, description = "Devices the plan allows; null means unlimited.") Integer devices,
		@Schema(nullable = true, description = "Whether cancelling now refunds the current plan's payment and ends that plan at once. After an upgrade, the plan before it then stays until its paid period ends. Null when it can't be cancelled here (a store or complimentary plan) or the payment hasn't arrived yet.") Boolean canCancelWithRefund,
		@Schema(nullable = true, description = "Rupees that cancelling now gives back.", example = "50") BigDecimal refundableAmount,
		@Schema(nullable = true) WebRefundResponse refund, @Schema(nullable = true) WebPaymentResponse lastPayment,
		@Schema(nullable = true, description = "A lower plan that starts at the next renewal.", example = "Plus") String scheduledPlanName,
		@Schema(nullable = true) Instant scheduledOn) {

	public enum Status {
		FREE, ACTIVE,
		/** Cancelled, but the plan stays until {@code endsOn}. */
		CANCELLED
	}

}
