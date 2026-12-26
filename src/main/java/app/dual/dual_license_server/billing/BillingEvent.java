package app.dual.dual_license_server.billing;

import java.time.Instant;

import lombok.With;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * A provider webhook event, stored by its event id before processing (a repeat is ignored).
 * {@code payload} is the raw JSON; {@code error} holds what went wrong (never secrets).
 * {@code redactedAt} is when a deleted user's email, phone and name were removed from the payload.
 */
@With
@Document("billing_events")
public record BillingEvent(@Id String id, Subscription.Source source, String type, String payload, @Indexed(name = "receivedAt") Instant receivedAt,
		Instant processedAt, String error, Instant redactedAt) {
}
