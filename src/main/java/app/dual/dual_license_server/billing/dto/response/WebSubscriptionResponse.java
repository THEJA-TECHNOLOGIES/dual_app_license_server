package app.dual.dual_license_server.billing.dto.response;

import java.math.BigDecimal;
import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;

import app.dual.dual_license_server.billing.BillingPeriod;
import app.dual.dual_license_server.billing.Subscription;

@Schema(name = "WebSubscription", description = "What the website's Manage subscription page shows (read-only).")
public record WebSubscriptionResponse(@Schema(example = "asha@example.com") String email, @Schema(example = "Asha") String name,
		@Schema(example = "personal_plus") String planCode, @Schema(example = "Plus") String planName, Status status,
		@Schema(nullable = true, description = "Who takes the payment; null on Free.") Subscription.Source source,
		@Schema(nullable = true, description = "Store of a RevenueCat subscription.", example = "APP_STORE") String store,
		@Schema(nullable = true, description = "Where a store subscription is managed.") String managementUrl,
		@Schema(nullable = true) BillingPeriod period,
		@Schema(nullable = true, description = "Rupees per month; null when not paid monthly in INR through Razorpay.", example = "149") BigDecimal monthlyAmount,
		@Schema(nullable = true, description = "Null when it won't renew.") Instant renewsOn,
		@Schema(nullable = true, description = "When the plan ends; null while it renews.") Instant endsOn,
		@Schema(nullable = true, description = "First Razorpay payment of this subscription.") Instant firstPaidOn,
		@Schema(nullable = true, description = "Razorpay's method of the latest payment.", example = "upi") String paymentMethod,
		@Schema(example = "3") long accountsUsed, @Schema(nullable = true, description = "Null means unlimited.") Integer accountsLimit,
		@Schema(nullable = true, description = "Devices the plan allows; null means unlimited.") Integer devices) {

	public enum Status {
		FREE, ACTIVE,
		/** Cancelled, but the plan stays until {@code endsOn}. */
		CANCELLED
	}

}
