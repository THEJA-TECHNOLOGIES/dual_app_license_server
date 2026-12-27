package app.dual.dual_license_server.user.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(description = "The `deletionToken` from `POST /v1/account-deletion/verify`.")
public record AccountDeletionConfirmRequest(@NotBlank @Size(max = 128) String deletionToken) {

	@Override
	public String toString() {
		return "AccountDeletionConfirmRequest[]";
	}

}
