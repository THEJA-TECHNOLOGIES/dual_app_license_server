package app.dual.dual_license_server.admin.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import app.dual.dual_license_server.admin.StaffRole;

@Schema(description = "A new staff member: an email in the allowed Google Workspace domain, a name and a role.")
public record StaffInviteRequest(@Schema(example = "ravi@theja.in") @NotBlank @Email @Size(max = 254) String email,
		@Schema(example = "Ravi Kumar") @NotBlank @Size(max = 80) String name, @NotNull StaffRole role,
		@Schema(example = "Joining support") @NotBlank @Size(min = 5, max = 500) String reason) {
}
