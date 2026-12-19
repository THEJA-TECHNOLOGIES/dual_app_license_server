package app.dual.dual_license_server.admin.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "The email code was right. Send an authenticator code with `pendingToken` to `/admin/v1/auth/totp` within 5 minutes. `ENROLL`: first sign-in, add `secret` (or scan `otpauthUri`) to an authenticator app first.")
public record AdminPendingSignInResponse(String pendingToken, Next next,
		@Schema(description = "`ENROLL` only.", nullable = true) String otpauthUri,
		@Schema(description = "`ENROLL` only: Base32 TOTP secret.", nullable = true) String secret) {

	public enum Next {
		TOTP, ENROLL
	}

	@Override
	public String toString() {
		return "AdminPendingSignInResponse[next=" + this.next + "]";
	}

}
