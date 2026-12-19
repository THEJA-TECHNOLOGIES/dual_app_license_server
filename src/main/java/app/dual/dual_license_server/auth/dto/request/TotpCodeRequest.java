package app.dual.dual_license_server.auth.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(description = "The authenticator app's current 6-digit code.")
public record TotpCodeRequest(@Schema(example = "123456") @NotBlank @Size(max = 10) String code) {

	@Override
	public String toString() {
		return "TotpCodeRequest[]";
	}

}
