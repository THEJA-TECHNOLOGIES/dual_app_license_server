package app.dual.dual_license_server.admin.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(description = "Why (5 to 500 characters), a current authenticator code (step-up) and the Business name typed again.")
public record AdminDeleteBusinessRequest(@Schema(example = "Owner asked on ticket 4821") @NotBlank @Size(min = 5, max = 500) String reason,
		@Schema(example = "492039") @Size(max = 10) String totpCode,
		@Schema(description = "Must equal the Business name.", example = "Acme Digital") @NotBlank @Size(max = 200) String confirmName) {

	@Override
	public String toString() {
		return "AdminDeleteBusinessRequest[reason=" + this.reason + "]";
	}

}
