package app.dual.dual_license_server.admin;

import java.util.List;

import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.oauth2.jwt.Jwt;

/** Authentication for a request carrying a valid admin access token. */
class StaffAuthenticationToken extends AbstractAuthenticationToken {

	private final StaffPrincipal principal;

	private final Jwt jwt;

	StaffAuthenticationToken(Jwt jwt) {
		super(List.of());
		this.jwt = jwt;
		this.principal = new StaffPrincipal(jwt.getSubject(), jwt.getClaimAsString("sid"));
		setAuthenticated(true);
	}

	@Override
	public StaffPrincipal getPrincipal() {
		return this.principal;
	}

	@Override
	public Jwt getCredentials() {
		return this.jwt;
	}

}
