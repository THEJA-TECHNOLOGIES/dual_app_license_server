package app.dual.dual_license_server.admin.dto.response;

import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;

import app.dual.dual_license_server.billing.Subscription;

@Schema(description = "A user's App Store or Google Play subscription (through RevenueCat), read-only.")
public record AdminStoreSubscriptionResponse(@Schema(example = "REVENUECAT") Subscription.Source provider,
		@Schema(nullable = true, example = "APP_STORE") String store, @Schema(example = "pro") String planCode,
		Subscription.Status status, @Schema(nullable = true) Instant expiresAt) {
}
