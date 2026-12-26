package app.dual.dual_license_server.business.event;

import java.time.Instant;

/** A Business's Owner cancelled their deletion request; the listener tells support. */
public record BusinessDeletionCancelledEvent(String businessId, String businessName, Instant cancelledAt) {
}
