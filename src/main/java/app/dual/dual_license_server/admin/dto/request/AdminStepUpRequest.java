package app.dual.dual_license_server.admin.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(description = "Why (5 to 500 characters) and a current authenticator code, or the emailed step-up code for staff without an authenticator.")
public record AdminStepUpRequest(@Schema(example = "User asked on ticket 4821") @NotBlank @Size(min = 5, max = 500) String reason,
		@Schema(example = "492039") @Size(max = 10) String totpCode) {

	@Override
	public String toString() {
		return "AdminStepUpRequest[reason=" + this.reason + "]";
	}

}
