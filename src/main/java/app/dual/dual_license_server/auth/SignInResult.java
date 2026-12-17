package app.dual.dual_license_server.auth;

import app.dual.dual_license_server.common.security.AccessToken;
import app.dual.dual_license_server.common.security.IssuedRefreshToken;
import app.dual.dual_license_server.device.Device;
import app.dual.dual_license_server.user.User;

/** Outcome of a sign-in or refresh, mapped to the response by {@code AuthMapper}. */
public record SignInResult(User user, Device device, AccessToken accessToken, IssuedRefreshToken refreshToken) {

	@Override
	public String toString() {
		// Never print tokens.
		return "SignInResult[user=" + this.user.id() + ", device=" + this.device.id() + "]";
	}

}
