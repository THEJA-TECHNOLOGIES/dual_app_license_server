package app.dual.dual_license_server.admin;

import java.time.Instant;

import app.dual.dual_license_server.admin.dto.response.AdminSessionResponse;

/**
 * A started or refreshed staff session: the response body, and the refresh token with the
 * session's absolute end, which {@link AdminRefreshCookie} turns into the HttpOnly cookie (the
 * token is never in the body).
 */
public record AdminSession(AdminSessionResponse response, String refreshToken, Instant expiresAt) {

	@Override
	public String toString() {
		return "AdminSession[response=" + this.response + ", expiresAt=" + this.expiresAt + "]";
	}

}
