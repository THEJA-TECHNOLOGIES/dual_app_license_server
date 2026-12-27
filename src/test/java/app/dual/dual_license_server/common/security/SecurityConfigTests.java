package app.dual.dual_license_server.common.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Date;
import java.util.Map;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import app.dual.dual_license_server.TestcontainersConfiguration;
import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.device.Device;
import app.dual.dual_license_server.device.Device.Platform;
import app.dual.dual_license_server.device.DeviceRepository;
import app.dual.dual_license_server.user.User;
import app.dual.dual_license_server.user.User.Edition;
import app.dual.dual_license_server.user.UserRepository;

/**
 * Checks the access-token rules against a test-only endpoint ({@code /v1/test/principal}),
 * so these checks do not depend on any real endpoint.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = "management.server.port=0")
@AutoConfigureWebTestClient
@Import({ TestcontainersConfiguration.class, SecurityConfigTests.PrincipalController.class })
class SecurityConfigTests {

	@Autowired
	WebTestClient client;

	@Autowired
	TokenService tokens;

	@Autowired
	DeviceRepository devices;

	@Autowired
	JwtProperties properties;

	@Autowired
	UserRepository users;

	@LocalManagementPort
	int managementPort;

	@TestConfiguration(proxyBeanMethods = false)
	@RestController
	static class PrincipalController {

		@GetMapping("/v1/test/principal")
		Map<String, String> principal(@AuthenticationPrincipal CurrentPrincipal principal) {
			return Map.of("userId", principal.userId(), "deviceId", principal.deviceId(), "plan", principal.plan());
		}

	}

	/** An active device of a user, creating the user (active) if needed. */
	Device activeDevice(String userId) {
		Instant now = Instant.now();
		this.users.findById(userId)
			.switchIfEmpty(this.users.insert(new User(userId, null, User.Status.ACTIVE, "free", now, null, null, null, null, null, null, null, null, null)))
			.block();
		return this.devices.insert(new Device(Ids.newId(), userId, Ids.newId(), Platform.ANDROID, "Pixel", "3.0", now, now, null, null, null, null, null))
			.block();
	}

	@Test
	void noTokenIs401ProblemDetails() {
		this.client.get().uri("/v1/test/principal").exchange()
			.expectStatus().isUnauthorized()
			.expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
			.expectBody().jsonPath("$.status").isEqualTo(401);
	}

	@Test
	void validTokenForActiveDeviceIs200WithThePrincipal() {
		String userId = Ids.newId();
		Device device = activeDevice(userId);
		String token = this.tokens.issueAccessToken(userId, device.id(), "pro", Edition.PERSONAL).value();

		this.client.get().uri("/v1/test/principal").headers(h -> h.setBearerAuth(token)).exchange()
			.expectStatus().isOk()
			.expectBody()
			.jsonPath("$.userId").isEqualTo(userId)
			.jsonPath("$.deviceId").isEqualTo(device.id())
			.jsonPath("$.plan").isEqualTo("pro");
	}

	@Test
	void tokenIsRejectedAfterTheDeviceIsRemoved() {
		String userId = Ids.newId();
		Device device = activeDevice(userId);
		String token = this.tokens.issueAccessToken(userId, device.id(), "free", Edition.PERSONAL).value();
		this.devices.save(device.withRevokedAt(Instant.now())).block();

		this.client.get().uri("/v1/test/principal").headers(h -> h.setBearerAuth(token)).exchange()
			.expectStatus().isUnauthorized()
			.expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
	}

	@Test
	void tokenOfADisabledUserIsRejected() {
		String userId = Ids.newId();
		Device device = activeDevice(userId);
		String token = this.tokens.issueAccessToken(userId, device.id(), "free", Edition.PERSONAL).value();
		User user = this.users.findById(userId).block();
		this.users.save(new User(user.id(), user.email(), User.Status.DISABLED, user.planCode(), user.createdAt(), null, null, null, null, null, null, null, null, null)).block();

		this.client.get().uri("/v1/test/principal").headers(h -> h.setBearerAuth(token)).exchange()
			.expectStatus().isUnauthorized();
	}

	@Test
	void tokenForSomeoneElsesDeviceIsRejected() {
		Device device = activeDevice(Ids.newId());
		String token = this.tokens.issueAccessToken(Ids.newId(), device.id(), "free", Edition.PERSONAL).value();

		this.client.get().uri("/v1/test/principal").headers(h -> h.setBearerAuth(token)).exchange()
			.expectStatus().isUnauthorized();
	}

	@Test
	void tokenSignedWithAnotherKeyIsRejected() throws Exception {
		String userId = Ids.newId();
		Device device = activeDevice(userId);
		SigningKeys other = new SigningKeys(TestSigningKeys.generate("k-other"));
		String forged = sign(other, this.properties.issuer(), userId, device.id());

		this.client.get().uri("/v1/test/principal").headers(h -> h.setBearerAuth(forged)).exchange()
			.expectStatus().isUnauthorized();
	}

	@Test
	void tokenWithAnotherIssuerIsRejected(@Autowired SigningKeys keys) throws Exception {
		String userId = Ids.newId();
		Device device = activeDevice(userId);
		String wrongIssuer = sign(keys, "https://evil.example", userId, device.id());

		this.client.get().uri("/v1/test/principal").headers(h -> h.setBearerAuth(wrongIssuer)).exchange()
			.expectStatus().isUnauthorized();
	}

	@Test
	void noGeneratedPassword(@Autowired org.springframework.context.ApplicationContext context) {
		// Spring Boot logs "Using generated security password" only when it creates this in-memory
		// user store; with the JWT resource server configured there must be none.
		assertThat(context.getBeanNamesForType(
				org.springframework.security.core.userdetails.ReactiveUserDetailsService.class)).isEmpty();
	}

	@Test
	void authRoutesArePublic() {
		// Reaches the controller without a token: an empty body is a validation error, not 401.
		this.client.post().uri("/v1/auth/email/start").exchange().expectStatus().isBadRequest();
	}

	@Test
	void healthStaysPublicOnTheManagementPort() {
		WebTestClient management = WebTestClient.bindToServer().baseUrl("http://localhost:" + this.managementPort).build();
		management.get().uri("/actuator/health/liveness").exchange().expectStatus().isOk();
		management.get().uri("/actuator/env").exchange().expectStatus().isUnauthorized();
	}

	static String sign(SigningKeys keys, String issuer, String userId, String deviceId) throws Exception {
		Instant now = Instant.now();
		JWTClaimsSet claims = new JWTClaimsSet.Builder().issuer(issuer).audience("app").subject(userId).claim("did", deviceId)
			.claim("plan", "pro").issueTime(Date.from(now)).expirationTime(Date.from(now.plusSeconds(600))).build();
		SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.ES256).keyID(keys.keyId()).build(), claims);
		jwt.sign(new ECDSASigner(keys.privateKey()));
		return jwt.serialize();
	}

}
