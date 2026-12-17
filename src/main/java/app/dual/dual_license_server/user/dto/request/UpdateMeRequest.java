package app.dual.dual_license_server.user.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Profile fields to change.")
public record UpdateMeRequest(
		@Schema(description = "Trimmed, 1 to 80 characters.", example = "Asha Rao") String displayName) {
}
