package app.dual.dual_license_server.billing.dto.response;

import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;

import app.dual.dual_license_server.billing.BillingPeriod;
import app.dual.dual_license_server.billing.Subscription;

@Schema(name = "Subscription", description = "The caller's current subscription.")
public record SubscriptionResponse(Subscription.Source source, @Schema(example = "plus") String planCode, BillingPeriod period,
		Subscription.Status status, @Schema(nullable = true) Instant currentPeriodEnd, boolean cancelAtPeriodEnd,
		@Schema(example = "1") int seats,
		@Schema(nullable = true, description = "Store of a RevenueCat subscription.", example = "APP_STORE") String store,
		@Schema(nullable = true, description = "Where a RevenueCat subscription is managed.") String managementUrl) {
}
