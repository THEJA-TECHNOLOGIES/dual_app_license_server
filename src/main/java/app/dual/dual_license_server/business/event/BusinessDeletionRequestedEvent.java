package app.dual.dual_license_server.business.event;

import java.time.Instant;

/** A Business's Owner asked for it to be deleted; the listener tells support. */
public record BusinessDeletionRequestedEvent(String businessId, String businessName, String reason, Instant requestedAt) {

	/** The reason is the customer's free text, so only the id is shown. */
	@Override
	public String toString() {
		return "BusinessDeletionRequestedEvent[businessId=" + this.businessId + "]";
	}

}
