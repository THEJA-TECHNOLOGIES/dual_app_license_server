package app.dual.dual_license_server.billing.event;

import app.dual.dual_license_server.billing.Payment;

/** An Owner or Billing member asked Theja support to refund {@code payment}. */
public record RefundRequestedEvent(String businessId, String businessName, Payment payment, String requester, String reason) {

	@Override
	public String toString() {
		return "RefundRequestedEvent[businessId=" + this.businessId + "]";
	}

}
