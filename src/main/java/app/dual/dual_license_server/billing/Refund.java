package app.dual.dual_license_server.billing;

import java.time.Instant;

import lombok.Builder;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * A refund of a Razorpay payment (one per Razorpay refund id), amount in minor units. PENDING until
 * Razorpay's webhook says how it ended ({@code processedAt}). {@code staffId} is null for a refund
 * made in the Razorpay dashboard or automatically ({@link AutoRefund}). {@code planEnded} is true when this refund ended the subscription.
 */
@Builder
@Document("refunds")
public record Refund(@Id String id, @Indexed(name = "paymentId") String paymentId,
		@Indexed(name = "razorpayRefundId", unique = true) String razorpayRefundId, long amount, String currency, Status status,
		String reason, String staffId, Instant createdAt, Instant processedAt, Boolean planEnded) {

	public enum Status {
		PENDING, PROCESSED, FAILED
	}

}
