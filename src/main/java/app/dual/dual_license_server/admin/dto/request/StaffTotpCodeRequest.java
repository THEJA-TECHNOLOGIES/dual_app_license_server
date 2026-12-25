package app.dual.dual_license_server.admin.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;

@Schema(description = "A current authenticator code, or the emailed step-up code.")
public record StaffTotpCodeRequest(@Schema(example = "492039") @Size(max = 10) String totpCode) {

	@Override
	public String toString() {
		return "StaffTotpCodeRequest[]";
	}

}
