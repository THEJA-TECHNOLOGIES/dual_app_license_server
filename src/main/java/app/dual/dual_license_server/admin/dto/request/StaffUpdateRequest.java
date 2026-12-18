package app.dual.dual_license_server.admin.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import app.dual.dual_license_server.admin.Staff;
import app.dual.dual_license_server.admin.StaffRole;

@Schema(description = "A new role and/or status (ACTIVE or DISABLED), why, and a current authenticator code (step-up).")
public record StaffUpdateRequest(@Schema(nullable = true) StaffRole role, @Schema(nullable = true) Staff.Status status,
		@Schema(example = "Moved to finance") @NotBlank @Size(min = 5, max = 500) String reason,
		@Schema(example = "492039") @Size(max = 10) String totpCode) {

	@Override
	public String toString() {
		return "StaffUpdateRequest[role=" + this.role + ", status=" + this.status + "]";
	}

}
