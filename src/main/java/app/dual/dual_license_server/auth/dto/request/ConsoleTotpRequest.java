package app.dual.dual_license_server.auth.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(description = "The `pendingToken` from console email sign-in and the authenticator app's current code.")
public record ConsoleTotpRequest(@NotBlank @Size(max = 200) String pendingToken,
		@Schema(example = "123456") @NotBlank @Size(max = 10) String code) {

	@Override
	public String toString() {
		return "ConsoleTotpRequest[]";
	}

}
