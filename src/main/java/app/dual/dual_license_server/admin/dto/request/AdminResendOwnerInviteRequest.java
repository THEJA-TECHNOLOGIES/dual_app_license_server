package app.dual.dual_license_server.admin.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(description = "Why, and optionally a new Owner email (needed when no Owner invite is left; also fixes a mistyped one).")
public record AdminResendOwnerInviteRequest(
		@Schema(example = "owner@acme.example", nullable = true) @Email @Size(max = 254) String ownerEmail,
		@Schema(nullable = true) @Size(max = 80) String ownerName,
		@Schema(example = "Owner never got the email, ticket 5402") @NotBlank @Size(min = 5, max = 500) String reason) {

	@Override
	public String toString() {
		return "AdminResendOwnerInviteRequest[]";
	}

}
