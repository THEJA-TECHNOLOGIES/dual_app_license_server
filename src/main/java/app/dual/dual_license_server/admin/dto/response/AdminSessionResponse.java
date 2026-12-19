package app.dual.dual_license_server.admin.dto.response;

import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "An admin access token (10 minutes, `aud: admin`; keep it in memory only) and the staff member. The refresh token is never in the body: it is set as an HttpOnly cookie (the session lasts 8 hours and ends after 30 minutes without a refresh).")
public record AdminSessionResponse(String accessToken,
		@Schema(description = "When the access token expires; refresh about a minute earlier.", example = "2026-12-19T10:10:00Z") Instant accessTokenExpiresAt,
		SignedInStaffResponse staff) {

	@Override
	public String toString() {
		return "AdminSessionResponse[accessTokenExpiresAt=" + this.accessTokenExpiresAt + ", staff=" + this.staff + "]";
	}

}
