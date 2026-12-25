package app.dual.dual_license_server.admin.dto.response;

import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;

import app.dual.dual_license_server.billing.Subscription;

@Schema(description = "A webhook event of Razorpay or RevenueCat and what became of it.")
public record AdminBillingEventResponse(String id, Subscription.Source source, String type, Instant receivedAt,
		@Schema(description = "Null while it is not processed.", nullable = true) Instant processedAt,
		@Schema(description = "What went wrong the last time.", nullable = true) String error,
		@Schema(description = "The raw JSON; OWNER and FINANCE only, null for other roles.", nullable = true) String payload) {
}
