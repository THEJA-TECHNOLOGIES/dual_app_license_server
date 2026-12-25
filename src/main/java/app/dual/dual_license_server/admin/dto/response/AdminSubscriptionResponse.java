package app.dual.dual_license_server.admin.dto.response;

import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;

import app.dual.dual_license_server.billing.BillingPeriod;
import app.dual.dual_license_server.billing.Subscription;

@Schema(description = "A subscription of a user or a Business from any source.")
public record AdminSubscriptionResponse(String id, BillingOwnerResponse owner, Subscription.Source source,
		@Schema(example = "business-plus") String planCode, @Schema(nullable = true) BillingPeriod period, Subscription.Status status,
		int seats, @Schema(nullable = true) Instant currentPeriodEnd, boolean cancelAtPeriodEnd,
		@Schema(description = "A complimentary plan without an end.") boolean lifetime,
		@Schema(description = "When the plan was taken away; null while it holds.", nullable = true) Instant planEndedAt,
		@Schema(description = "The provider's id.", example = "sub_Mx1") String externalId,
		@Schema(description = "RevenueCat only.", nullable = true, example = "PLAY_STORE") String store, Instant createdAt) {
}
