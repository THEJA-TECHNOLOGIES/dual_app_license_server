package app.dual.dual_license_server.admin.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(description = "A code from the new authenticator.")
public record StaffTotpConfirmRequest(@Schema(example = "492039") @NotBlank @Size(max = 10) String code) {

	@Override
	public String toString() {
		return "StaffTotpConfirmRequest[]";
	}

}
