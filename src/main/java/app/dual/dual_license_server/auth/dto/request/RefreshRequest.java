package app.dual.dual_license_server.auth.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(description = "The current refresh token; it is used up and replaced.")
public record RefreshRequest(
		@Schema(example = "Jt3mQ0x2b9pVd8zK1uA7cE4fH6iL5nR0sT2wY3xZ9q") @NotBlank @Size(max = 128) String refreshToken) {

	@Override
	public String toString() {
		return "RefreshRequest[]";
	}

}
