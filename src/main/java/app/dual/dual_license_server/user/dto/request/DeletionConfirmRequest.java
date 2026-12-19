package app.dual.dual_license_server.user.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(description = "The 6-digit code emailed by `POST /v1/me/deletion/start`.")
public record DeletionConfirmRequest(@Schema(example = "482913") @NotBlank @Size(max = 10) String code) {

	@Override
	public String toString() {
		return "DeletionConfirmRequest[]";
	}

}
