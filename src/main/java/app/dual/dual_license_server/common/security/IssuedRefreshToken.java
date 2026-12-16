package app.dual.dual_license_server.common.security;

import java.time.Instant;

/** A new refresh token: {@code value} goes to the app once; only its hash is stored. */
public record IssuedRefreshToken(String value, String familyId, Instant expiresAt) {

	@Override
	public String toString() {
		return "IssuedRefreshToken[familyId=" + this.familyId + ", expiresAt=" + this.expiresAt + "]";
	}

}
