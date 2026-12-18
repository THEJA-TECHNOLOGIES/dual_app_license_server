package app.dual.dual_license_server.admin.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "An admin access token (10 minutes, `aud: admin`) and a refresh token (the session lasts 8 hours and ends after 30 minutes without a refresh).")
public record AdminSessionResponse(String accessToken, String refreshToken, SignedInStaffResponse staff) {

	@Override
	public String toString() {
		return "AdminSessionResponse[staff=" + this.staff + "]";
	}

}
