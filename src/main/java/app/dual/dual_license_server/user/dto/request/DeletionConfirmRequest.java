package app.dual.dual_license_server.user.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(description = "The 6-digit code emailed by `POST /v1/me/deletion/start`.")
public record DeletionConfirmRequest(@Schema(example = "482913") @NotBlank @Size(max = 10) String code,
		@Schema(description = "For a user who signs in with Apple: a fresh `authorizationCode` from Apple, so Sign in with Apple can be revoked even if none was sent at sign-in. Optional; a bad one never stops the deletion.", nullable = true) @Size(max = 1024) String appleAuthorizationCode) {

	@Override
	public String toString() {
		return "DeletionConfirmRequest[]";
	}

}
