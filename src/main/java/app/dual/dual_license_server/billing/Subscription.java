package app.dual.dual_license_server.billing;

import java.time.Instant;

import lombok.Builder;
import lombok.With;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.PersistenceCreator;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * A paid subscription of a user or a Business. {@code externalId} is the provider's id (Razorpay
 * subscription id). {@code planEndedAt} is set once the plan was taken away after cancellation or
 * completion; {@code cancelRetryAt} marks an immediate cancel that failed and the hourly job
 * retries. A RevenueCat subscription (one per user, {@code externalId} {@code revenuecat:<userId>})
 * also holds {@code store} (APP_STORE, PLAY_STORE...), {@code productId} and {@code managementUrl};
 * its {@code currentPeriodEnd} is when access ends and {@code cancelAtPeriodEnd} means it won't renew.
 * {@code shortUrl} is Razorpay's page to pay or update the payment method.
 */
@With
@Builder
@Document("subscriptions")
@CompoundIndex(name = "owner", def = "{'ownerType': 1, 'ownerId': 1}")
public record Subscription(@Id String id, OwnerType ownerType, String ownerId, Source source,
		@Indexed(name = "externalId", unique = true) String externalId, String planCode, String razorpayPlanId,
		BillingPeriod period, String region, int seats, Status status, Instant currentPeriodEnd, boolean cancelAtPeriodEnd,
		Instant planEndedAt, Instant cancelRetryAt, Instant createdAt, Instant updatedAt, String store, String productId,
		String managementUrl, boolean lifetime, String shortUrl) {

	@PersistenceCreator
	public Subscription(String id, OwnerType ownerType, String ownerId, Source source, String externalId,
			String planCode, String razorpayPlanId, BillingPeriod period, String region, int seats, Status status,
			Instant currentPeriodEnd, boolean cancelAtPeriodEnd, Instant planEndedAt, Instant cancelRetryAt,
			Instant createdAt, Instant updatedAt, String store, String productId, String managementUrl,
			Boolean lifetime, String shortUrl) {
		this(id, ownerType, ownerId, source, externalId, planCode, razorpayPlanId, period, region, seats, status,
				currentPeriodEnd, cancelAtPeriodEnd, planEndedAt, cancelRetryAt, createdAt, updatedAt, store, productId,
				managementUrl, Boolean.TRUE.equals(lifetime), shortUrl);
	}

	public enum OwnerType {
		USER, BUSINESS
	}

	public enum Source {
		RAZORPAY, REVENUECAT, COMPLIMENTARY
	}

	public enum Status {
		CREATED, ACTIVE, PENDING, HALTED, CANCELLED, COMPLETED,
		/** RevenueCat: the store is retrying a failed charge (the plan stays). */
		BILLING_ISSUE,
		/** RevenueCat: nothing gives access any more. */
		EXPIRED
	}

}
