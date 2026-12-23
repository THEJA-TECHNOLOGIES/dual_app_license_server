package app.dual.dual_license_server.admin.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import app.dual.dual_license_server.user.User;

@Schema(description = "Create a new plan in MongoDB; code is generated as <edition>_<name> in lowercase.")
public record AdminCreatePlanRequest(@NotNull User.Edition edition,
		@Schema(example = "Plus") @NotBlank @Size(max = 80) String name, boolean paid, @Min(0) int tier,
		@Schema(nullable = true, example = "Plus") @Size(max = 80) String revenuecatEntitlement,
		@NotNull @Valid PlanLimitsRequest limits, @NotNull Boolean active,
		@Schema(example = "Create Personal Plus plan") @NotBlank @Size(min = 5, max = 500) String reason,
		@Schema(example = "492039") @Size(max = 10) String totpCode) {

	@Override
	public String toString() {
		return "AdminCreatePlanRequest[edition=" + this.edition + ", name=" + this.name + ", reason=" + this.reason + "]";
	}

}
