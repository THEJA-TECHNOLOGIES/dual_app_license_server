package app.dual.dual_license_server.billing;

import java.time.Instant;

import lombok.Builder;
import lombok.With;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * A price of a plan for a region (ISO country code; {@code US} is the fallback) and period, linked
 * to the Razorpay plan that charges it. {@code amount} is in minor units, per seat for Business
 * plans. Never edited: a new price replaces an old one (the newest active one wins), and
 * deactivating hides it from new checkouts.
 */
@With
@Builder
@Document("plan_prices")
@CompoundIndex(name = "plan_region_period_created", def = "{'planCode': 1, 'region': 1, 'period': 1, 'createdAt': -1}")
public record PlanPrice(@Id String id, String planCode, String region, BillingPeriod period, String currency, long amount,
		@Indexed(name = "razorpayPlanId", unique = true) String razorpayPlanId, boolean active, Instant createdAt,
		String createdBy) {

	/** The region every country without its own price uses. */
	public static final String FALLBACK_REGION = "US";

}
