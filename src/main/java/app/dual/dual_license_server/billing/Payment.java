package app.dual.dual_license_server.billing;

import java.time.Instant;

import lombok.Builder;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * A charge of a subscription; stored once per Razorpay payment id. Amount in minor units;
 * {@code method} is Razorpay's (card, upi, netbanking, wallet...), null when it sent none;
 * {@code invoiceUrl} is the Razorpay invoice's page, null until it could be fetched; {@code kind} is
 * SUBSCRIPTION for payments stored before it existed.
 */
@Builder
@Document("payments")
public record Payment(@Id String id, @Indexed(name = "subscriptionId") String subscriptionId, Subscription.OwnerType ownerType,
		String ownerId, @Indexed(name = "razorpayPaymentId", unique = true) String razorpayPaymentId, String razorpayInvoiceId,
		long amount, String currency, String status, Instant paidAt, String method,
		String invoiceUrl, Kind kind) {

	public enum Kind {
		/** A charge for a period of the plan. */
		SUBSCRIPTION,
		/** Extra seats, or a Personal upgrade, for the rest of a period already paid for. */
		SEAT_TOPUP
	}

	public Payment {
		if (kind == null) {
			kind = Kind.SUBSCRIPTION;
		}
	}
}
