package app.dual.dual_license_server.auth.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import app.dual.dual_license_server.device.DeviceInfo;

@Schema(description = "The emailed code plus the device signing in.")
public record EmailVerifyRequest(@Schema(example = "asha@example.com") @NotBlank @Email @Size(max = 254) String email,
		@Schema(description = "The 6-digit code from the email.", example = "482913") @NotBlank @Pattern(regexp = "\\d{6}") String code,
		@NotNull @Valid DeviceInfo device) {

	@Override
	public String toString() {
		return "EmailVerifyRequest[device=" + this.device + "]";
	}

}
