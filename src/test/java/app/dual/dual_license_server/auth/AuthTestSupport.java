package app.dual.dual_license_server.auth;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.NimbusReactiveJwtDecoder;

import app.dual.dual_license_server.common.Ids;

/**
 * Shared test helpers: a local RSA key standing in for Google's and Apple's, ID-token
 * builders, decoders that trust that key (with the production validators), a capturing email
 * sender, and random client IPs so rate-limit counters never leak between tests.
 */
public final class AuthTestSupport {

	static final String GOOGLE_CLIENT_ID = "test-client.apps.googleusercontent.com";

	static final String APPLE_AUDIENCE = "app.dual.test";

	public static final String ADMIN_CLIENT_ID = "admin-client.apps.googleusercontent.com";

	/** Test properties matching the audiences above; trust X-Forwarded-For so each test has its own IP. */
	static final String[] PROPERTIES = { "app.trust-proxy=true", "app.auth.google.client-ids=" + GOOGLE_CLIENT_ID,
			"app.auth.apple.audiences=" + APPLE_AUDIENCE };

	private static final KeyPair PROVIDER_KEY = rsa();

	private AuthTestSupport() {
	}

	public static IdTokenDecoders decoders() {
		AuthProperties properties = new AuthProperties(null, new AuthProperties.Google(List.of(GOOGLE_CLIENT_ID)),
				new AuthProperties.Apple(List.of(APPLE_AUDIENCE)));
		RSAPublicKey key = (RSAPublicKey) PROVIDER_KEY.getPublic();
		NimbusReactiveJwtDecoder google = NimbusReactiveJwtDecoder.withPublicKey(key).signatureAlgorithm(SignatureAlgorithm.RS256).build();
		google.setJwtValidator(SocialTokenConfig.googleValidator(properties));
		NimbusReactiveJwtDecoder apple = NimbusReactiveJwtDecoder.withPublicKey(key).signatureAlgorithm(SignatureAlgorithm.RS256).build();
		apple.setJwtValidator(SocialTokenConfig.appleValidator(properties));
		NimbusReactiveJwtDecoder adminGoogle = NimbusReactiveJwtDecoder.withPublicKey(key).signatureAlgorithm(SignatureAlgorithm.RS256).build();
		adminGoogle.setJwtValidator(SocialTokenConfig.googleValidator(List.of(ADMIN_CLIENT_ID)));
		return new IdTokenDecoders(google, apple, adminGoogle);
	}

	/** Name a Google token carries in tests (real Google tokens have it with the profile scope). */
	public static final String GOOGLE_NAME = "Google Name";

	public static String googleToken(String sub, String email, boolean emailVerified) {
		return token("https://accounts.google.com", GOOGLE_CLIENT_ID, sub, email, emailVerified, 600, GOOGLE_NAME);
	}

	/** A Google token of the Theja Admin web client; {@code hd} is the Workspace domain (null: none). */
	public static String adminGoogleToken(String email, String hd, boolean emailVerified) {
		try {
			Instant now = Instant.now();
			JWTClaimsSet.Builder claims = new JWTClaimsSet.Builder().issuer("https://accounts.google.com")
				.audience(ADMIN_CLIENT_ID)
				.subject("g-" + email)
				.issueTime(java.util.Date.from(now.minusSeconds(5)))
				.expirationTime(java.util.Date.from(now.plusSeconds(600)))
				.claim("email", email)
				.claim("email_verified", emailVerified)
				.claim("name", "Staff Name");
			if (hd != null) {
				claims.claim("hd", hd);
			}
			SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("provider").build(), claims.build());
			jwt.sign(new RSASSASigner(PROVIDER_KEY.getPrivate()));
			return jwt.serialize();
		}
		catch (Exception ex) {
			throw new IllegalStateException(ex);
		}
	}

	public static String appleToken(String sub, String email) {
		return token("https://appleid.apple.com", APPLE_AUDIENCE, sub, email, email != null, 600);
	}

	public static String token(String issuer, String audience, String sub, String email, boolean emailVerified, long ttlSeconds) {
		return token(issuer, audience, sub, email, emailVerified, ttlSeconds, null);
	}

	public static String token(String issuer, String audience, String sub, String email, boolean emailVerified, long ttlSeconds,
			String name) {
		try {
			Instant now = Instant.now();
			JWTClaimsSet.Builder claims = new JWTClaimsSet.Builder().issuer(issuer).audience(audience).subject(sub)
				.issueTime(java.util.Date.from(now.minusSeconds(5)))
				.expirationTime(java.util.Date.from(now.plusSeconds(ttlSeconds)));
			if (email != null) {
				claims.claim("email", email).claim("email_verified", emailVerified);
			}
			if (name != null) {
				claims.claim("name", name);
			}
			SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("provider").build(), claims.build());
			jwt.sign(new RSASSASigner(PROVIDER_KEY.getPrivate()));
			return jwt.serialize();
		}
		catch (Exception ex) {
			throw new IllegalStateException(ex);
		}
	}

	public static Map<String, Object> device(String installId) {
		return Map.of("installId", installId, "platform", "ANDROID", "model", "Pixel 9", "appVersion", "3.0.0", "osVersion", "15");
	}

	public static String randomIp() {
		ThreadLocalRandom r = ThreadLocalRandom.current();
		return "10." + r.nextInt(256) + "." + r.nextInt(256) + "." + r.nextInt(1, 255);
	}

	public static String randomEmail() {
		return "user-" + Ids.newId() + "@example.com";
	}

	private static KeyPair rsa() {
		try {
			KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
			generator.initialize(2048);
			return generator.generateKeyPair();
		}
		catch (Exception ex) {
			throw new IllegalStateException(ex);
		}
	}

}
