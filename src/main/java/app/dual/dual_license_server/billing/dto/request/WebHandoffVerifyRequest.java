package app.dual.dual_license_server.billing.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(description = "The `code` from `POST /v1/web/subscription/handoff`.")
public record WebHandoffVerifyRequest(@NotBlank @Size(max = 128) String code) {

	@Override
	public String toString() {
		return "WebHandoffVerifyRequest[]";
	}

}
