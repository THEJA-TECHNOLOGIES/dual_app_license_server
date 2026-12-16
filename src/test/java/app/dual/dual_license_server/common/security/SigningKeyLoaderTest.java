package app.dual.dual_license_server.common.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.nio.charset.StandardCharsets;
import java.security.Signature;

import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import org.junit.jupiter.api.Test;

class SigningKeyLoaderTest {

	@Test
	void loadsPrivatePublicAndKidFromOneJwk() throws Exception {
		ECKey jwk = TestSigningKeys.generate("2026-12-k1");
		SigningKeys keys = SigningKeyLoader.load(jwk.toJSONString());

		assertThat(keys.keyId()).isEqualTo("2026-12-k1");
		assertThat(keys.publicKey().getW()).isEqualTo(jwk.toECPublicKey().getW());

		// The private and public parts belong together.
		byte[] message = "check".getBytes(StandardCharsets.UTF_8);
		Signature signer = Signature.getInstance("SHA256withECDSA");
		signer.initSign(keys.privateKey());
		signer.update(message);
		byte[] signature = signer.sign();
		Signature verifier = Signature.getInstance("SHA256withECDSA");
		verifier.initVerify(keys.publicKey());
		verifier.update(message);
		assertThat(verifier.verify(signature)).isTrue();
	}

	@Test
	void publicJwkHasNoPrivatePart() {
		SigningKeys keys = SigningKeyLoader.load(TestSigningKeys.generate("k1").toJSONString());
		assertThat(keys.publicJwk().isPrivate()).isFalse();
		assertThat(keys.publicJwk().getKeyID()).isEqualTo("k1");
	}

	@Test
	void rejectsOtherCurves() throws Exception {
		String p384 = new ECKeyGenerator(Curve.P_384).keyID("k1").generate().toJSONString();
		assertThatIllegalStateException().isThrownBy(() -> SigningKeyLoader.load(p384)).withMessageContaining("P-256");
	}

	@Test
	void rejectsAPublicOnlyJwk() {
		String publicOnly = TestSigningKeys.generate("k1").toPublicJWK().toJSONString();
		assertThatIllegalStateException().isThrownBy(() -> SigningKeyLoader.load(publicOnly)).withMessageContaining("private");
	}

	@Test
	void rejectsAJwkWithoutKid() throws Exception {
		String noKid = new ECKeyGenerator(Curve.P_256).generate().toJSONString();
		assertThatIllegalStateException().isThrownBy(() -> SigningKeyLoader.load(noKid)).withMessageContaining("kid");
	}

	@Test
	void rejectsGarbageWithoutEchoingIt() {
		String garbage = "{\"kty\":\"EC\",\"d\":\"c2VjcmV0LXZhbHVl\"";
		assertThatIllegalStateException().isThrownBy(() -> SigningKeyLoader.load(garbage))
			.withMessageNotContaining("c2VjcmV0LXZhbHVl");
	}

	@Test
	void ephemeralKeyIsAPrivateP256Jwk() {
		SigningKeys keys = SigningKeyLoader.ephemeral(SigningKeyLoader.EPHEMERAL_KEY_ID);
		assertThat(keys.jwk().getCurve()).isEqualTo(Curve.P_256);
		assertThat(keys.jwk().isPrivate()).isTrue();
		assertThat(keys.keyId()).isEqualTo("dev-ephemeral");
	}

}
