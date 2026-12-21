package app.dual.dual_license_server.billing.event;

import java.time.Instant;

/**
 * A billing email to send after the change is stored; the listener loads the subscription (and
 * payment) by id. {@code previousPlanCode} is set for {@link Kind#PLAN_CHANGED} and
 * {@link Kind#BACK_TO_FREE}; {@code nextChargeAt} for {@link Kind#PAYMENT_FAILED} (Razorpay's next attempt, when sent)
 * and {@link Kind#STORE_BILLING_ISSUE} (the store's grace end, when sent); {@code halted} when a payment failure is
 * the final one (Razorpay stopped retrying).
 */
public record BillingEmailEvent(Kind kind, String subscriptionId, String paymentId, String previousPlanCode, Instant nextChargeAt,
		boolean halted) {

	public enum Kind {
		PLAN_ACTIVATED, PLAN_CHANGED, PAYMENT_RECEIPT, PAYMENT_FAILED, SUBSCRIPTION_CANCELLED, BACK_TO_FREE, STORE_BILLING_ISSUE,
		COMPLIMENTARY_GRANTED
	}

}
