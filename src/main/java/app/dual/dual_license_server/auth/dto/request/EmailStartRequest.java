package app.dual.dual_license_server.auth.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import app.dual.dual_license_server.auth.SignInClient;
import app.dual.dual_license_server.auth.SignInIntent;

@Schema(description = "Address to send a 6-digit code to (trimmed and lower-cased), and whether the user is signing in or creating an account.")
public record EmailStartRequest(@Schema(example = "asha@example.com") @NotBlank @Email @Size(max = 254) String email,
		@Schema(example = "SIGN_IN") @NotNull SignInIntent intent,
		@Schema(description = "`CONSOLE` for the Business console: `SIGN_IN` for Owner, Admin, Billing and workspace-manager members; `SIGN_UP` only with a pending invite that gives console access. Default `APP`.", example = "APP", nullable = true) SignInClient client) {
}
