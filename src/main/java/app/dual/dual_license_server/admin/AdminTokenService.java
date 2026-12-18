package app.dual.dual_license_server.admin;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.springframework.stereotype.Service;

import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.common.security.AccessToken;
import app.dual.dual_license_server.common.security.JwtProperties;
import app.dual.dual_license_server.common.security.SigningKeys;

/** Theja Admin access tokens: ES256 with the access-token key, {@code aud admin}, 10 minutes. */
@Service
public class AdminTokenService {

	static final String ADMIN_AUDIENCE = "admin";

	static final Duration ACCESS_TOKEN_TTL = Duration.ofMinutes(10);

	private final SigningKeys keys;

	private final ECDSASigner signer;

	private final JwtProperties properties;

	private final Clock clock;

	public AdminTokenService(SigningKeys keys, JwtProperties properties, Clock clock) throws JOSEException {
		this.keys = keys;
		this.signer = new ECDSASigner(keys.privateKey());
		this.properties = properties;
		this.clock = clock;
	}

	/** Claims {@code iss aud sub role sid iat exp jti}, header {@code kid} and {@code typ JWT}. */
	AccessToken issue(Staff staff, String sessionId) {
		Instant now = this.clock.instant();
		Instant expiresAt = now.plus(ACCESS_TOKEN_TTL);
		JWTClaimsSet claims = new JWTClaimsSet.Builder().issuer(this.properties.issuer())
			.audience(ADMIN_AUDIENCE)
			.subject(staff.id())
			.claim("role", staff.role().name())
			.claim("sid", sessionId)
			.issueTime(Date.from(now))
			.expirationTime(Date.from(expiresAt))
			.jwtID(Ids.newId())
			.build();
		SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.ES256).keyID(this.keys.keyId())
			.type(JOSEObjectType.JWT)
			.build(), claims);
		try {
			jwt.sign(this.signer);
		}
		catch (JOSEException ex) {
			throw new IllegalStateException("Cannot sign admin access token", ex);
		}
		return new AccessToken(jwt.serialize(), expiresAt);
	}

}
