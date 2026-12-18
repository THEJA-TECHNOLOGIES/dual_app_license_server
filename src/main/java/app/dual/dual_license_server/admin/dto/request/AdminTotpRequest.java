package app.dual.dual_license_server.admin.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(description = "The `pendingToken` from the Google step and a code from the authenticator app.")
public record AdminTotpRequest(@NotBlank @Size(max = 128) String pendingToken,
		@Schema(example = "492039") @NotBlank @Size(max = 10) String code) {

	@Override
	public String toString() {
		return "AdminTotpRequest[]";
	}

}
