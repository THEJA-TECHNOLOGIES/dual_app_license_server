package app.dual.dual_license_server.admin.dto.response;

import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;

import app.dual.dual_license_server.common.PlanProperties;
import app.dual.dual_license_server.user.User;

@Schema(description = "A plan as stored (Theja Admin).")
public record AdminPlanResponse(@Schema(example = "personal_plus") String code, User.Edition edition, @Schema(example = "Plus") String name,
		PlanProperties.Plan limits, boolean paid, int tier, @Schema(nullable = true) String revenuecatEntitlement, boolean active,
		Instant updatedAt, @Schema(description = "Staff id, or `seed`.") String updatedBy) {
}
