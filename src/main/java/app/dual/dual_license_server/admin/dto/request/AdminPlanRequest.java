package app.dual.dual_license_server.admin.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

@Schema(description = "The Business's plan and bought seats, and why.")
public record AdminPlanRequest(
		@Schema(example = "business-pro") @NotBlank @Pattern(regexp = "business-(free|plus|pro)", message = "must be a Business plan") String planCode,
		@Schema(example = "25", description = "At least the seats in use (members using a seat and pending invites).") @NotNull @Min(0) Integer seats,
		@Schema(example = "Upgrade, invoice INV-2026-0412") @NotBlank @Size(min = 5, max = 500) String reason) {
}
