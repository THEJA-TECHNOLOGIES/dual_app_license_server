package app.dual.dual_license_server.auth;

import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Sign-in settings ({@code app.auth.*}). Secret values come from the environment.
 *
 * @param codePepper server secret used to HMAC sign-in codes before storing them
 * @param google accepted Google OAuth client ids (token audiences)
 * @param apple accepted Apple audiences (iOS bundle id, web service id)
 */
@ConfigurationProperties("app.auth")
public record AuthProperties(String codePepper, @DefaultValue Google google, @DefaultValue Apple apple) {

	public record Google(@DefaultValue List<String> clientIds) {
	}

	public record Apple(@DefaultValue List<String> audiences) {
	}

	@Override
	public String toString() {
		// Never print the pepper.
		return "AuthProperties[google=" + this.google + ", apple=" + this.apple + "]";
	}

}
