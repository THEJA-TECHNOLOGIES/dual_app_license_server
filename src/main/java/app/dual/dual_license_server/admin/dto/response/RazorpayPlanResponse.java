package app.dual.dual_license_server.admin.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "A plan in the Razorpay account that no price links to yet.")
public record RazorpayPlanResponse(@Schema(example = "plan_NB2kLz7S4qL9xA") String id, @Schema(example = "Plus") String name,
		@Schema(example = "monthly") String period, @Schema(example = "5000") long amount, @Schema(example = "INR") String currency) {
}
