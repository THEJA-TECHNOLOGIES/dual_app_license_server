package app.dual.dual_license_server.admin.dto.response;

import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;

import app.dual.dual_license_server.billing.BillingPeriod;

@Schema(description = "A plan price (Theja Admin). Amount in minor units, per seat for Business plans.")
public record AdminPriceResponse(String id, @Schema(example = "plus") String planCode, @Schema(example = "IN") String region,
		BillingPeriod period, @Schema(example = "INR") String currency, @Schema(example = "5000") long amount,
		@Schema(example = "plan_NB2kLz7S4qL9xA") String razorpayPlanId, boolean active, Instant createdAt,
		@Schema(description = "Staff id.") String createdBy) {
}
