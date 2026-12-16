package app.dual.dual_license_server.common.security;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Access-token signing settings ({@code app.jwt.*}). The key comes from the environment
 * ({@code APP_JWT_SIGNING_KEY}), never from committed config.
 *
 * @param signingKey EC P-256 private key, PEM-encoded PKCS#8; required under {@code prod}
 * @param keyId value of the {@code kid} header on every token; required under {@code prod}
 * @param issuer value of the {@code iss} claim, checked on every request
 */
@ConfigurationProperties("app.jwt")
public record JwtProperties(String signingKey, String keyId, @DefaultValue("https://api.dual.app") String issuer) {

	@Override
	public String toString() {
		// Never print the key.
		return "JwtProperties[keyId=" + this.keyId + ", issuer=" + this.issuer + "]";
	}

}
