package app.dual.dual_license_server.admin.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "A new authenticator, not active until `/admin/v1/me/totp/confirm` gets a code from it within 5 minutes.")
public record StaffTotpSetupResponse(String otpauthUri, @Schema(description = "Base32 TOTP secret.") String secret) {

	@Override
	public String toString() {
		return "StaffTotpSetupResponse[]";
	}

}
