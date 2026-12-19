package app.dual.dual_license_server.billing.event;

import java.time.Instant;

/**
 * A billing email to send after the change is stored; the listener loads the subscription (and
 * payment) by id. {@code previousPlanCode} is set for {@link Kind#PLAN_CHANGED} and
 * {@link Kind#BACK_TO_FREE}; {@code nextChargeAt} only for {@link Kind#PAYMENT_FAILED}, when Razorpay sent it; {@code halted} when that
 * failure is the final one (Razorpay stopped retrying).
 */
public record BillingEmailEvent(Kind kind, String subscriptionId, String paymentId, String previousPlanCode, Instant nextChargeAt,
		boolean halted) {

	public enum Kind {
		PLAN_ACTIVATED, PLAN_CHANGED, PAYMENT_RECEIPT, PAYMENT_FAILED, SUBSCRIPTION_CANCELLED, BACK_TO_FREE
	}

}
