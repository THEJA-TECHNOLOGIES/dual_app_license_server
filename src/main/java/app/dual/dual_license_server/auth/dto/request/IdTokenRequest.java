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
		@NotNull @Valid DeviceInfo device, @Schema(example = "SIGN_IN") @NotNull SignInIntent intent,
		@Schema(description = "`SIGN_UP` only (trimmed, 1 to 80 characters). Defaults to the provider's name (Google); Apple sends none, so the app sends it. May be left out by an invited Owner: the name given at onboarding is used.", example = "Asha Rao", nullable = true) String displayName,
		@Schema(description = "Sign-up from an invite link: the link's token, so an expired invite answers 410 `/problems/invite-expired`. Optional.", nullable = true) @Size(max = 128) String inviteToken,
		@Schema(description = "Apple only: the `authorizationCode` Apple returned with the ID token. Kept as a refresh token, so Sign in with Apple can be revoked when the account is deleted. A 404 does not use it up: send it again to `/v1/auth/oauth/sign-up`. Optional; a bad one never fails the sign-in.", nullable = true) @Size(max = 1024) String appleAuthorizationCode) {

	@Override
	public String toString() {
		return "IdTokenRequest[device=" + this.device + ", intent=" + this.intent + "]";
	}

}
