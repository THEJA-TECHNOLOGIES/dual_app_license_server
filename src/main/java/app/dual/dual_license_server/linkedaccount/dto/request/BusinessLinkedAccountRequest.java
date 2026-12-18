package app.dual.dual_license_server.linkedaccount.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import app.dual.dual_license_server.linkedaccount.LinkedAccount;
import app.dual.dual_license_server.linkedaccount.LinkedAccount.Type;

@Schema(name = "BusinessLinkedAccountCreate", description = "A new linked account of a workspace; the server creates its id.")
public record BusinessLinkedAccountRequest(
		@Schema(description = "Trimmed, 1 to 60 characters.", example = "Bakery WhatsApp") @NotNull @Size(max = 200) String label,
		@Schema(description = "Must be one of the workspace's allowed types.", example = "WHATSAPP") @NotNull Type type,
		@Schema(description = "Phone number or username; stored encrypted, unique within the workspace.", example = "+919876543210", nullable = true) @Size(max = 100) String identifier,
		@Schema(description = "`CUSTOM` only, and required there: lower-case host, no scheme or path.", example = "mail.example.com", nullable = true) @Size(max = 253) @Pattern(regexp = LinkedAccount.HOST_PATTERN, message = "must be a lower-case host name") String domain,
		@Schema(description = "`#RRGGBB`.", example = "#25D366", nullable = true) @Pattern(regexp = "^#[0-9A-Fa-f]{6}$", message = "must be #RRGGBB") String color) {

	@Override
	public String toString() {
		return "BusinessLinkedAccountRequest[type=" + this.type + "]";
	}

}
