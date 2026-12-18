package app.dual.dual_license_server.license.dto.response;

import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = "License", description = "A signed license for this device, plus its main claims for convenience. The app verifies `license` itself.")
public record LicenseResponse(
		@Schema(description = "ES256 JWT, header `typ: license+jwt`. Claims: iss, sub, did, ed, plan, lim, pol (Business members only: requireLock, allowedTypes), iat, exp, grace, jti.", example = "eyJ0eXAiOiJsaWNlbnNlK2p3dCIsImtpZCI6IjIwMjYtMTIta2EiLCJhbGciOiJFUzI1NiJ9...") String license,
		@Schema(description = "`free`, `plus` or `pro`.", example = "free") String plan, LimitsResponse limits,
		@Schema(description = "The token's `exp`.", example = "2026-12-24T10:00:00Z") Instant expiresAt,
		@Schema(description = "The token's `grace`: after `exp` and before this, the plan still applies with a renew banner.", example = "2027-01-07T10:00:00Z") Instant graceUntil,
		@Schema(description = "Server time when issued, so the app can notice a clock set backwards.", example = "2026-12-17T10:00:00Z") Instant serverTime) {

	@Override
	public String toString() {
		return "LicenseResponse[plan=" + this.plan + ", expiresAt=" + this.expiresAt + "]";
	}

}
