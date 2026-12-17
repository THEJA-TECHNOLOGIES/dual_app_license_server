package app.dual.dual_license_server.auth.dto.response;

import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;

/** Response body of every successful sign-in and of a refresh. */
@Schema(name = "SignInResult", description = "Token pair plus the signed-in user and device. Send `accessToken` as `Authorization: Bearer ...`; keep `refreshToken` in secure storage.")
public record SignInResponse(
		@Schema(description = "ES256 JWT, 15 minutes. Claims: sub (user), did (device), plan.", example = "eyJhbGciOiJFUzI1NiIsImtpZCI6IjIwMjYtMTIta2EifQ...") String accessToken,
		@Schema(example = "2026-12-16T10:15:00Z") Instant accessTokenExpiresAt,
		@Schema(description = "Opaque, single use; exchange at `/v1/auth/refresh`.", example = "Jt3mQ0x2b9pVd8zK1uA7cE4fH6iL5nR0sT2wY3xZ9q") String refreshToken,
		@Schema(example = "2027-01-15T10:00:00Z") Instant refreshTokenExpiresAt, SignInUserResponse user,
		SignInDeviceResponse device) {

	@Override
	public String toString() {
		// Never print tokens.
		return "SignInResponse[user=" + this.user + ", device=" + this.device + "]";
	}

}
