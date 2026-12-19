package app.dual.dual_license_server.common.security;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Access-token signing settings ({@code app.jwt.*}). The key comes from the environment
 * ({@code APP_JWT_SIGNING_KEY}), never from committed config.
 *
 * @param signingKey EC P-256 private JWK as JSON ({@code kty EC, crv P-256, x, y, d, kid});
 * its {@code kid} goes in every token header. Required under {@code prod}.
 * @param issuer value of the {@code iss} claim, checked on every request; required under {@code prod}
 * ({@code APP_JWT_ISSUER}), {@code http://localhost:8080} elsewhere
 */
@ConfigurationProperties("app.jwt")
public record JwtProperties(String signingKey, @DefaultValue("http://localhost:8080") String issuer) {

	@Override
	public String toString() {
		// Never print the key.
		return "JwtProperties[issuer=" + this.issuer + "]";
	}

}
