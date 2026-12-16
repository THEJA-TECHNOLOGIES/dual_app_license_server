package app.dual.dual_license_server.auth;

import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;

import app.dual.dual_license_server.common.security.AccessToken;
import app.dual.dual_license_server.common.security.IssuedRefreshToken;
import app.dual.dual_license_server.device.Device;
import app.dual.dual_license_server.user.User;

/** Response body of every successful sign-in and of a refresh. */
@Schema(description = "Token pair plus the signed-in user and device. Send `accessToken` as `Authorization: Bearer ...`; keep `refreshToken` in secure storage.")
public record SignInResult(
		@Schema(description = "ES256 JWT, 15 minutes. Claims: sub (user), did (device), plan.", example = "eyJhbGciOiJFUzI1NiIsImtpZCI6IjIwMjYtMTIta2EifQ...") String accessToken,
		@Schema(example = "2026-12-16T10:15:00Z") Instant accessTokenExpiresAt,
		@Schema(description = "Opaque, single use; exchange at `/v1/auth/refresh`.", example = "Jt3mQ0x2b9pVd8zK1uA7cE4fH6iL5nR0sT2wY3xZ9q") String refreshToken,
		@Schema(example = "2027-01-15T10:00:00Z") Instant refreshTokenExpiresAt, UserView user, DeviceView device) {

	@Schema(name = "SignInUser")
	public record UserView(@Schema(example = "01936f39-0c1d-7a2b-8c3d-4e5f60718293") String id,
			@Schema(description = "Absent for an Apple user who hid their email.", example = "asha@example.com", nullable = true) String email,
			@Schema(description = "`free`, `plus` or `pro`.", example = "free") String planCode) {
	}

	@Schema(name = "SignInDevice")
	public record DeviceView(@Schema(example = "01936f3a-7b2c-7d4e-9f10-2a3b4c5d6e7f") String id) {
	}

	static SignInResult of(User user, String deviceId, AccessToken access, IssuedRefreshToken refresh) {
		return new SignInResult(access.value(), access.expiresAt(), refresh.value(), refresh.expiresAt(),
				new UserView(user.id(), user.email(), user.planCode()), new DeviceView(deviceId));
	}

	@Override
	public String toString() {
		// Never print tokens.
		return "SignInResult[user=" + this.user.id() + ", device=" + this.device.id() + "]";
	}

}
