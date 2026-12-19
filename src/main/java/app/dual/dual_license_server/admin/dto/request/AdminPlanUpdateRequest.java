package app.dual.dual_license_server.admin.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

@Schema(description = "A plan's display name, limits and whether it is offered, with a reason (5 to 500) and a current authenticator code.")
public record AdminPlanUpdateRequest(@Schema(example = "Plus") @NotBlank @Size(max = 80) String name,
		@NotNull @Valid PlanLimitsRequest limits, @Schema(description = "False hides it from the public plan list and new checkouts.") @NotNull Boolean active,
		@Schema(example = "Raise Plus to 6 accounts") @NotBlank @Size(min = 5, max = 500) String reason,
		@Schema(example = "492039") @Size(max = 10) String totpCode) {

	@Override
	public String toString() {
		return "AdminPlanUpdateRequest[name=" + this.name + ", reason=" + this.reason + "]";
	}

}
