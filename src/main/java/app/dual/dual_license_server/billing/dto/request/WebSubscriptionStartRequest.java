package app.dual.dual_license_server.billing.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(description = "The address of the Dual App account.")
public record WebSubscriptionStartRequest(@Schema(example = "asha@example.com") @NotBlank @Email @Size(max = 254) String email) {

	@Override
	public String toString() {
		return "WebSubscriptionStartRequest[]";
	}

}
