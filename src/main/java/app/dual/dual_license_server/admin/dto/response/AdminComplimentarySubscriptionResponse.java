package app.dual.dual_license_server.admin.dto.response;

import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;

import app.dual.dual_license_server.billing.BillingPeriod;
import app.dual.dual_license_server.billing.SubscriptionService;

@Schema(description = "An active complimentary subscription granted by Theja Admin.")
public record AdminComplimentarySubscriptionResponse(
		String planCode,
		SubscriptionService.ComplimentaryMode mode,
		@Schema(nullable = true) BillingPeriod period,
		int seats,
		@Schema(nullable = true, description = "Null when mode is LIFETIME.") Instant currentPeriodEnd,
		Instant createdAt,
		Instant updatedAt) {
}
