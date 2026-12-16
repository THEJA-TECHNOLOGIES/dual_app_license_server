package app.dual.dual_license_server.common.security;

import java.util.List;

import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.oauth2.jwt.Jwt;

/** Authentication for a request carrying a valid access token. */
public class DeviceAuthenticationToken extends AbstractAuthenticationToken {

	private final CurrentPrincipal principal;

	private final Jwt jwt;

	public DeviceAuthenticationToken(Jwt jwt) {
		super(List.of());
		this.jwt = jwt;
		this.principal = new CurrentPrincipal(jwt.getSubject(), jwt.getClaimAsString("did"), jwt.getClaimAsString("plan"));
		setAuthenticated(true);
	}

	@Override
	public CurrentPrincipal getPrincipal() {
		return this.principal;
	}

	@Override
	public Jwt getCredentials() {
		return this.jwt;
	}

}
