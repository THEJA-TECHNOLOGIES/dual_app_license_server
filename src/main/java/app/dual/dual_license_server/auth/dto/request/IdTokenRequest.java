package app.dual.dual_license_server.auth.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import app.dual.dual_license_server.auth.SignInIntent;
import app.dual.dual_license_server.device.DeviceInfo;

@Schema(description = "An ID token from Google or Apple sign-in on the device, the device signing in, and whether the user is signing in or creating an account.")
public record IdTokenRequest(
		@Schema(description = "The provider's ID token (JWT) as returned to the app.", example = "eyJhbGciOiJSUzI1NiIsImtpZCI6Ij...") @NotBlank @Size(max = 8192) String idToken,
		@NotNull @Valid DeviceInfo device, @Schema(example = "SIGN_IN") @NotNull SignInIntent intent) {

	@Override
	public String toString() {
		return "IdTokenRequest[device=" + this.device + ", intent=" + this.intent + "]";
	}

}
