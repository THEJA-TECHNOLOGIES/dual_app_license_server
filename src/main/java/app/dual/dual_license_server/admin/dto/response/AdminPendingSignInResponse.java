package app.dual.dual_license_server.admin.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "The email code was right. Send an authenticator code with `pendingToken` to `/admin/v1/auth/totp` within 5 minutes. `CHOOSE`: no authenticator yet; add `secret` (or scan `otpauthUri`) to an authenticator app first, or call `/admin/v1/auth/skip-totp`. `ENROLL`: the same, but skipping is not allowed (`app.admin.require-totp`).")
public record AdminPendingSignInResponse(String pendingToken, Next next,
		@Schema(description = "`CHOOSE` and `ENROLL` only.", nullable = true) String otpauthUri,
		@Schema(description = "`CHOOSE` and `ENROLL` only: Base32 TOTP secret.", nullable = true) String secret) {

	public enum Next {
		TOTP, ENROLL, CHOOSE
	}

	@Override
	public String toString() {
		return "AdminPendingSignInResponse[next=" + this.next + "]";
	}

}
