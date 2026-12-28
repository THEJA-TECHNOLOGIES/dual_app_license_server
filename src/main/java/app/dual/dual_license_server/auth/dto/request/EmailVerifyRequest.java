package app.dual.dual_license_server.auth.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import app.dual.dual_license_server.auth.SignInClient;
import app.dual.dual_license_server.device.DeviceInfo;

@Schema(description = "The emailed code plus the device signing in.")
public record EmailVerifyRequest(@Schema(example = "asha@example.com") @NotBlank @Email @Size(max = 254) String email,
		@Schema(description = "The 6-digit code from the email.", example = "482913") @NotBlank @Pattern(regexp = "\\d{6}") String code,
		@NotNull @Valid DeviceInfo device,
		@Schema(description = "Required when the code was requested with `SIGN_UP` (trimmed, 1 to 80 characters); ignored for `SIGN_IN`. May be left out by an invited Owner: the name given at onboarding is used.", example = "Asha Rao", nullable = true) String displayName,
		@Schema(description = "`CONSOLE` for the Business console: `SIGN_IN` for Owner, Admin, Billing and workspace-manager members; `SIGN_UP` only with a pending invite that gives console access (`inviteToken` required). Default `APP`.", example = "APP", nullable = true) SignInClient client,
		@Schema(description = "Sign-up from an invite link: the link's token, so an expired invite answers 410 `/problems/invite-expired`. Optional, except for a `CONSOLE` sign-up.", nullable = true) @Size(max = 128) String inviteToken) {

	@Override
	public String toString() {
		return "EmailVerifyRequest[device=" + this.device + "]";
	}

}
