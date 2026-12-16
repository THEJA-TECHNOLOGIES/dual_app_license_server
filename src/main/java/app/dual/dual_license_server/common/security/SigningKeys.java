package app.dual.dual_license_server.common.security;

import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.jwk.ECKey;

/** The ES256 signing key (a private EC P-256 JWK) and the parts tokens need from it. */
public record SigningKeys(ECKey jwk) {

	public ECPrivateKey privateKey() {
		try {
			return this.jwk.toECPrivateKey();
		}
		catch (JOSEException ex) {
			throw new IllegalStateException("Invalid signing key", ex);
		}
	}

	public ECPublicKey publicKey() {
		try {
			return this.jwk.toECPublicKey();
		}
		catch (JOSEException ex) {
			throw new IllegalStateException("Invalid signing key", ex);
		}
	}

	public String keyId() {
		return this.jwk.getKeyID();
	}

	/** Public half only, for verifying tokens (and, in phase 3, for the JWKS endpoint). */
	public ECKey publicJwk() {
		return this.jwk.toPublicJWK();
	}

	@Override
	public String toString() {
		return "SigningKeys[keyId=" + keyId() + "]";
	}

}
