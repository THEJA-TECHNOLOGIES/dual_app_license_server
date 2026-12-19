package app.dual.dual_license_server.auth.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Add this to an authenticator app (QR code of `otpauthUri`, or type `secret`), then enable with a code.")
public record ConsoleTotpSetupResponse(
		@Schema(example = "otpauth://totp/Dual%20App%20Console:asha%40example.com?secret=JBSWY3DPEHPK3PXP&issuer=Dual%20App%20Console&algorithm=SHA1&digits=6&period=30") String otpauthUri,
		@Schema(description = "Base32.", example = "JBSWY3DPEHPK3PXP") String secret) {

	@Override
	public String toString() {
		return "ConsoleTotpSetupResponse[]";
	}

}
