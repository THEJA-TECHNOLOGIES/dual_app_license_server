package app.dual.dual_license_server.common.security;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;

/**
 * Generates EC P-256 signing JWKs: for tests, and (via {@link #main}) to make a real
 * {@code APP_JWT_SIGNING_KEY}. Depends only on Nimbus, so it runs as a single-file program:
 * <pre>
 * java -cp ~/.m2/repository/com/nimbusds/nimbus-jose-jwt/10.9.1/nimbus-jose-jwt-10.9.1.jar \
 *   src/test/java/app/dual/dual_license_server/common/security/TestSigningKeys.java 2026-12-k1
 * </pre>
 */
public final class TestSigningKeys {

	private TestSigningKeys() {
	}

	/** A new private EC P-256 JWK with the given {@code kid}. */
	public static ECKey generate(String keyId) {
		try {
			return new ECKeyGenerator(Curve.P_256).keyID(keyId).keyUse(KeyUse.SIGNATURE).generate();
		}
		catch (JOSEException ex) {
			throw new IllegalStateException(ex);
		}
	}

	/** Prints a new private JWK as one line of JSON; the only argument is the {@code kid}. */
	public static void main(String[] args) {
		if (args.length != 1 || args[0].isBlank()) {
			System.err.println("usage: TestSigningKeys <kid>");
			System.exit(2);
		}
		System.out.println(generate(args[0]).toJSONString());
	}

}
