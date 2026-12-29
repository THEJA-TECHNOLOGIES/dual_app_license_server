package app.dual.dual_license_server.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.crypto.ECDSAVerifier;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;
import reactor.test.StepVerifier;

import app.dual.dual_license_server.billing.FakeApple;

/** The calls to Apple and the key setting, without a database. */
class AppleAuthClientTests {

	static final Instant NOW = Instant.parse("2030-01-01T10:00:00Z");

	static KeyPair keys(String curve) throws Exception {
		KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
		generator.initialize(new ECGenParameterSpec(curve));
		return generator.generateKeyPair();
	}

	static String base64(KeyPair keys) {
		return Base64.getEncoder().encodeToString(keys.getPrivate().getEncoded());
	}

	static AppleAuthClient client(String privateKey, String baseUrl) {
		return new AppleAuthClient(new AppleProperties("TEAM123456", "KEY1234567", privateKey, baseUrl, Duration.ofMillis(300)),
				Clock.fixed(NOW, ZoneOffset.UTC));
	}

	@Test
	void exchangesACodeAndRevokesWithAShortLivedClientSecret() throws Exception {
		KeyPair keys = keys("secp256r1");
		FakeApple apple = new FakeApple();
		AppleAuthClient client = client(base64(keys), apple.baseUrl());

		StepVerifier.create(client.exchange(FakeApple.code("a-1"), "app.dual.test"))
			.expectNext(new AppleAuthClient.Tokens("refresh-a-1", "a-1"))
			.verifyComplete();
		StepVerifier.create(client.revoke("refresh-a-1", "app.dual.test")).verifyComplete();

		Map<String, String> exchange = apple.forms("/auth/token").getFirst();
		assertThat(exchange).containsEntry("grant_type", "authorization_code").containsEntry("client_id", "app.dual.test")
			.containsEntry("code", FakeApple.code("a-1"));
		assertThat(apple.forms("/auth/revoke").getFirst()).containsEntry("token", "refresh-a-1")
			.containsEntry("token_type_hint", "refresh_token").containsEntry("client_id", "app.dual.test");

		SignedJWT secret = SignedJWT.parse(exchange.get("client_secret"));
		assertThat(secret.verify(new ECDSAVerifier((ECPublicKey) keys.getPublic()))).isTrue();
		assertThat(secret.getHeader().getAlgorithm()).isEqualTo(JWSAlgorithm.ES256);
		assertThat(secret.getHeader().getKeyID()).isEqualTo("KEY1234567");
		assertThat(secret.getJWTClaimsSet().getIssuer()).isEqualTo("TEAM123456");
		assertThat(secret.getJWTClaimsSet().getSubject()).isEqualTo("app.dual.test");
		assertThat(secret.getJWTClaimsSet().getAudience()).isEqualTo(List.of("https://appleid.apple.com"));
		assertThat(secret.getJWTClaimsSet().getIssueTime()).isEqualTo(NOW);
		assertThat(secret.getJWTClaimsSet().getExpirationTime()).isEqualTo(NOW.plus(Duration.ofMinutes(5)));
	}

	@Test
	void aRefusalOrSilenceIsAnErrorWithoutSecrets() throws Exception {
		FakeApple apple = new FakeApple();
		AppleAuthClient client = client(base64(keys("secp256r1")), apple.baseUrl());
		StepVerifier.create(client.exchange("used-up", "app.dual.test"))
			.expectErrorSatisfies(error -> assertThat(error).hasMessage("Apple answered 400 invalid_grant"))
			.verify();
		apple.staySilent("POST", "/auth/revoke");
		StepVerifier.create(client.revoke("refresh-a-1", "app.dual.test")).expectError().verify(Duration.ofSeconds(3));
	}

	@Test
	void readsTheKeyInEveryFormAnEnvFileCanHold() throws Exception {
		String base64 = base64(keys("secp256r1"));
		String lines = base64.substring(0, 64) + "\n" + base64.substring(64);
		String pem = "-----BEGIN PRIVATE KEY-----\n" + lines + "\n-----END PRIVATE KEY-----\n";
		for (String form : List.of(pem, pem.replace("\n", "\\n"), pem.replace("\n", ""), base64)) {
			assertThat(client(form, "http://localhost").enabled()).isTrue();
		}
	}

	@Test
	void aKeyThatCannotBeReadFailsStartupWithoutShowingIt() throws Exception {
		for (String bad : List.of("not-a-key", base64(keys("secp384r1")))) {
			assertThatThrownBy(() -> client(bad, "http://localhost")).hasMessageContaining("APP_APPLE_PRIVATE_KEY")
				.hasMessageNotContaining(bad)
				.hasNoCause();
		}
	}

	@Test
	void offWhileAnyValueIsEmpty() throws Exception {
		String key = base64(keys("secp256r1"));
		for (AppleProperties off : List.of(new AppleProperties("", "KEY", key, "http://localhost", Duration.ofSeconds(1)),
				new AppleProperties("TEAM", null, key, "http://localhost", Duration.ofSeconds(1)),
				new AppleProperties("TEAM", "KEY", " ", "http://localhost", Duration.ofSeconds(1)))) {
			assertThat(new AppleAuthClient(off, Clock.systemUTC()).enabled()).isFalse();
			assertThat(off.toString()).doesNotContain(key);
		}
	}

}
