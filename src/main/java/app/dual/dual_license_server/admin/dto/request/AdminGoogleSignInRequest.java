package app.dual.dual_license_server.admin.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(description = "A Google ID token from the Theja Admin web client.")
public record AdminGoogleSignInRequest(
		@Schema(example = "eyJhbGciOiJSUzI1NiIsImtpZCI6Ij...") @NotBlank @Size(max = 8192) String idToken) {

	@Override
	public String toString() {
		return "AdminGoogleSignInRequest[]";
	}

}
