package app.dual.dual_license_server.linkedaccount.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import app.dual.dual_license_server.linkedaccount.LinkedAccount;
import app.dual.dual_license_server.linkedaccount.LinkedAccount.Type;

@Schema(name = "LinkedAccountWrite", description = "A linked account as the app has it. Applied only when `version` is greater than the server's.")
public record LinkedAccountRequest(
		@Schema(description = "Trimmed, 1 to 60 characters.", example = "Work WhatsApp") @NotNull @Size(max = 200) String label,
		@Schema(example = "WHATSAPP") @NotNull Type type,
		@Schema(description = "Phone number or username; stored encrypted.", example = "+919876543210", nullable = true) @Size(max = 100) String identifier,
		@Schema(description = "`CUSTOM` only, and required there: lower-case host, no scheme or path.", example = "mail.example.com", nullable = true) @Size(max = 253) @Pattern(regexp = LinkedAccount.HOST_PATTERN, message = "must be a lower-case host name") String domain,
		@Schema(description = "`#RRGGBB`.", example = "#25D366", nullable = true) @Pattern(regexp = "^#[0-9A-Fa-f]{6}$", message = "must be #RRGGBB") String color,
		@Schema(example = "0") @NotNull Integer order,
		@Schema(description = "The app's version of this item; raise it on every change.", example = "3") @NotNull @PositiveOrZero Long version) {

	@Override
	public String toString() {
		return "LinkedAccountRequest[type=" + this.type + ", order=" + this.order + ", version=" + this.version + "]";
	}

}
