package app.dual.dual_license_server.auth.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(description = "Finishes a sign-in refused with `/problems/device-limit`.")
public record CompleteRequest(
		@Schema(description = "`pendingSignIn` from the 409 response (single use, 5 minutes).", example = "q3V1c2Vyc2lnbmlu...") @NotBlank @Size(max = 128) String pendingSignIn,
		@Schema(description = "Id of one of the user's devices listed in the 409 response.", example = "01936f3a-7b2c-7d4e-9f10-2a3b4c5d6e7f") @NotBlank @Size(max = 64) String removeDeviceId) {

	@Override
	public String toString() {
		return "CompleteRequest[removeDeviceId=" + this.removeDeviceId + "]";
	}

}
