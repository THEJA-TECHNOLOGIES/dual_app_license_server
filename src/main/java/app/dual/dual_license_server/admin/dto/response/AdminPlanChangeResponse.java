package app.dual.dual_license_server.admin.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "A plan before and after an edit.")
public record AdminPlanChangeResponse(AdminPlanResponse before, AdminPlanResponse after) {
}
