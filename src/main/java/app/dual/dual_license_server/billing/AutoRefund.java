package app.dual.dual_license_server.billing;

import java.time.Instant;
import java.util.List;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * A user's one automatic refund; the id is the user's, so there can never be a second. While
 * {@code completedAt} is null it is under way, or it failed part-way and can be tried again once
 * {@code lockedUntil} has passed. {@code planCode} and {@code paidOn} are of
 * the payment given back, {@code refundIds} the {@link Refund}s it made.
 */
@Document("auto_refunds")
public record AutoRefund(@Id String userId, String planCode, Instant paidOn, Instant requestedAt, Instant lockedUntil,
		Instant completedAt, List<String> refundIds) {
}
