package app.dual.dual_license_server.billing.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(description = "The address and the 6-digit code emailed by `POST /v1/web/subscription/start`.")
public record WebSubscriptionVerifyRequest(@Schema(example = "asha@example.com") @NotBlank @Email @Size(max = 254) String email,
		@Schema(example = "482913") @NotBlank @Size(max = 10) String code) {

	@Override
	public String toString() {
		return "WebSubscriptionVerifyRequest[]";
	}

}
