package app.dual.dual_license_server.admin.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(description = "The `pendingToken` of a `next: CHOOSE` sign-in.")
public record AdminSkipTotpRequest(@NotBlank @Size(max = 128) String pendingToken) {

	@Override
	public String toString() {
		return "AdminSkipTotpRequest[]";
	}

}
