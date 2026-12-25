package app.dual.dual_license_server.billing.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

import app.dual.dual_license_server.common.PlanProperties;
import app.dual.dual_license_server.user.User;

@Schema(name = "Plan", description = "An offered plan with its limits (-1 = unlimited) and its price per period, null when none exists.")
public record PublicPlanResponse(@Schema(example = "plus") String code, User.Edition edition, @Schema(example = "Plus") String name,
		PlanProperties.Plan limits, boolean paid,
		@Schema(description = "Order within the edition: 0 = free, higher = better plan", example = "1") Integer tier,
		@Schema(nullable = true) PublicPriceResponse monthly,
		@Schema(nullable = true) PublicPriceResponse yearly) {
}
