package app.dual.dual_license_server.linkedaccount.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

@Schema(name = "BusinessLinkedAccountUpdate", description = "Fields to change; null fields stay as they are. Raises the version.")
public record UpdateBusinessLinkedAccountRequest(
		@Schema(description = "Trimmed, 1 to 60 characters.", example = "Bakery WhatsApp", nullable = true) @Size(max = 200) String label,
		@Schema(description = "Phone number or username; unique within the workspace.", example = "+919876543210", nullable = true) @Size(max = 100) String identifier,
		@Schema(description = "`#RRGGBB`.", example = "#25D366", nullable = true) @Pattern(regexp = "^#[0-9A-Fa-f]{6}$", message = "must be #RRGGBB") String color) {

	@Override
	public String toString() {
		return "UpdateBusinessLinkedAccountRequest[]";
	}

}
