package app.dual.dual_license_server.auth.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import app.dual.dual_license_server.device.DeviceInfo;

@Schema(description = "Creates the account offered by a 404 `/problems/account-not-found` from a Google or Apple `SIGN_IN`.")
public record SocialSignUpRequest(
		@Schema(description = "`signUpToken` from the 404 response (single use, 10 minutes).", example = "Zk8pQ2v1c2lnbnVw...") @NotBlank @Size(max = 128) String signUpToken,
		@NotNull @Valid DeviceInfo device,
		@Schema(description = "Trimmed, 1 to 80 characters. Defaults to the provider's name kept with the token (Google). May be left out by an invited Owner: the name given at onboarding is used.", example = "Asha Rao", nullable = true) String displayName,
		@Schema(description = "Sign-up from an invite link: the link's token, so an expired invite answers 410 `/problems/invite-expired`. Optional.", nullable = true) @Size(max = 128) String inviteToken,
		@Schema(description = "After an Apple `SIGN_IN`: the same `authorizationCode` as sent there (Apple accepts it for 5 minutes). Optional; a bad one never fails the sign-up.", nullable = true) @Size(max = 1024) String appleAuthorizationCode) {

	@Override
	public String toString() {
		return "SocialSignUpRequest[device=" + this.device + "]";
	}

}
