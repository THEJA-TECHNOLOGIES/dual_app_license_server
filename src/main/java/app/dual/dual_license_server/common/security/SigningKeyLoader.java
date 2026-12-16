package app.dual.dual_license_server.common.security;

import java.text.ParseException;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.util.StringUtils;

/**
 * Loads the access-token signing key from {@code app.jwt.signing-key}: a private EC P-256
 * JWK as JSON, holding the private key, the public key and the {@code kid} together.
 * <p>
 * Outside {@code prod}, a missing key is replaced by a random one (tokens then stop working
 * after a restart), with a WARN. Under {@code prod} the key is required
 * ({@code RequiredProductionSettings}).
 */
@Configuration(proxyBeanMethods = false)
public class SigningKeyLoader {

	private static final Logger log = LoggerFactory.getLogger(SigningKeyLoader.class);

	static final String EPHEMERAL_KEY_ID = "dev-ephemeral";

	@Bean
	SigningKeys signingKeys(JwtProperties properties, Environment environment) {
		if (!StringUtils.hasText(properties.signingKey())) {
			if (environment.acceptsProfiles(Profiles.of("prod"))) {
				throw new IllegalStateException("APP_JWT_SIGNING_KEY is required under profile 'prod'");
			}
			log.warn("No app.jwt.signing-key set: using a random signing key. Tokens will not survive a restart.");
			return ephemeral(EPHEMERAL_KEY_ID);
		}
		return load(properties.signingKey());
	}

	/** Parses and checks a private EC P-256 JWK. Error messages never include key material. */
	static SigningKeys load(String json) {
		ECKey jwk;
		try {
			jwk = ECKey.parse(json);
		}
		catch (ParseException | RuntimeException ex) {
			throw new IllegalStateException("app.jwt.signing-key is not a valid EC JWK (JSON with kty EC)");
		}
		if (!Curve.P_256.equals(jwk.getCurve())) {
			throw new IllegalStateException("app.jwt.signing-key must use curve P-256, not " + jwk.getCurve());
		}
		if (!jwk.isPrivate()) {
			throw new IllegalStateException("app.jwt.signing-key has no private part ('d'); a public JWK cannot sign");
		}
		if (!StringUtils.hasText(jwk.getKeyID())) {
			throw new IllegalStateException("app.jwt.signing-key needs a 'kid'");
		}
		return new SigningKeys(jwk);
	}

	static SigningKeys ephemeral(String keyId) {
		try {
			return new SigningKeys(new ECKeyGenerator(Curve.P_256).keyID(keyId).keyUse(KeyUse.SIGNATURE).generate());
		}
		catch (JOSEException ex) {
			throw new IllegalStateException("Cannot generate an EC P-256 key", ex);
		}
	}

}
