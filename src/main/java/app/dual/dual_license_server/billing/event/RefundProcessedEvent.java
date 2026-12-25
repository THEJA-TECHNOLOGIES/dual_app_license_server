package app.dual.dual_license_server.billing.event;

/** Razorpay finished a refund; the listener emails the payer. */
public record RefundProcessedEvent(String refundId) {
}
