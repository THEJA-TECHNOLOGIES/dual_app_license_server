package app.dual.dual_license_server.auth;

import java.time.Instant;

import app.dual.dual_license_server.common.security.AccessToken;
import app.dual.dual_license_server.common.security.IssuedRefreshToken;
import app.dual.dual_license_server.device.Device;
import app.dual.dual_license_server.user.User;

/** Response body of every successful sign-in and of a refresh. */
public record SignInResult(String accessToken, Instant accessTokenExpiresAt, String refreshToken,
		Instant refreshTokenExpiresAt, UserView user, DeviceView device) {

	public record UserView(String id, String email, String planCode) {
	}

	public record DeviceView(String id) {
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
