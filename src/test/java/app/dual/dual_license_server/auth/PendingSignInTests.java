package app.dual.dual_license_server.auth;

import static app.dual.dual_license_server.auth.AuthTestSupport.device;
import static app.dual.dual_license_server.auth.AuthTestSupport.googleToken;
import static app.dual.dual_license_server.auth.AuthTestSupport.randomEmail;
import static app.dual.dual_license_server.auth.AuthTestSupport.randomIp;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Map;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.test.StepVerifier;

import app.dual.dual_license_server.TestcontainersConfiguration;
import app.dual.dual_license_server.common.Hashes;
import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.common.exception.ApiException;
import app.dual.dual_license_server.common.exception.ErrorCode;
import app.dual.dual_license_server.common.security.TokenService;
import app.dual.dual_license_server.device.Device.Platform;
import app.dual.dual_license_server.device.DeviceInfo;
import app.dual.dual_license_server.device.DeviceRepository;
import app.dual.dual_license_server.user.User;
import app.dual.dual_license_server.user.UserRepository;

/** The devices "Device limit" and "Finish sign-in by removing a device" scenarios. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = { "app.trust-proxy=true",
		"app.auth.google.client-ids=test-client.apps.googleusercontent.com", "app.auth.apple.audiences=app.dual.test" })
@AutoConfigureWebTestClient
@Import(TestcontainersConfiguration.class)
class PendingSignInTests {

	@TestBean
	IdTokenDecoders idTokenDecoders;

	static IdTokenDecoders idTokenDecoders() {
		return AuthTestSupport.decoders();
	}

	@Autowired
	WebTestClient client;

	@Autowired
	DeviceRepository devices;

	@Autowired
	PendingSignInRepository pendingSignIns;

	@Autowired
	TokenService tokens;

	@Autowired
	UserRepository users;

	/** A Free user signed in on install A, then refused on install B. */
	record AtLimit(String sub, String deviceA, String refreshA, String userId, String pendingSignIn) {
	}

	AtLimit freeUserAtTheLimit() {
		String sub = "g-" + Ids.newId();
		String email = randomEmail();
		String first = this.client.post().uri("/v1/auth/oauth/google").header("X-Forwarded-For", randomIp())
			.bodyValue(Map.of("idToken", googleToken(sub, email, true), "device", device("install-a"), "intent", "SIGN_UP"))
			.exchange().expectStatus().isOk().expectBody(String.class).returnResult().getResponseBody();

		String refused = this.client.post().uri("/v1/auth/oauth/google").header("X-Forwarded-For", randomIp())
			.bodyValue(Map.of("idToken", googleToken(sub, email, true), "device", device("install-b"), "intent", "SIGN_IN"))
			.exchange().expectStatus().isEqualTo(409).expectBody(String.class).returnResult().getResponseBody();

		return new AtLimit(sub, JsonPath.read(first, "$.device.id"), JsonPath.read(first, "$.refreshToken"),
				JsonPath.read(first, "$.user.id"), JsonPath.read(refused, "$.pendingSignIn"));
	}

	WebTestClient.ResponseSpec complete(String pendingSignIn, String removeDeviceId) {
		return this.client.post().uri("/v1/auth/complete").header("X-Forwarded-For", randomIp())
			.bodyValue(Map.of("pendingSignIn", pendingSignIn, "removeDeviceId", removeDeviceId)).exchange();
	}

	@Test
	void freeUsersSecondDeviceIs409WithTheExistingDeviceAPendingSignInAndNoTokens() {
		String sub = "g-" + Ids.newId();
		String email = randomEmail();
		String first = this.client.post().uri("/v1/auth/oauth/google").header("X-Forwarded-For", randomIp())
			.bodyValue(Map.of("idToken", googleToken(sub, email, true), "device", device("install-a"), "intent", "SIGN_UP"))
			.exchange().expectStatus().isOk().expectBody(String.class).returnResult().getResponseBody();
		String deviceA = JsonPath.read(first, "$.device.id");

		this.client.post().uri("/v1/auth/oauth/google").header("X-Forwarded-For", randomIp())
			.bodyValue(Map.of("idToken", googleToken(sub, email, true), "device", device("install-b"), "intent", "SIGN_IN"))
			.exchange().expectStatus().isEqualTo(409)
			.expectBody()
			.jsonPath("$.type").isEqualTo("/problems/device-limit")
			.jsonPath("$.maxDevices").isEqualTo(1)
			.jsonPath("$.devices[0].id").isEqualTo(deviceA)
			.jsonPath("$.devices.length()").isEqualTo(1)
			.jsonPath("$.pendingSignIn").isNotEmpty()
			.jsonPath("$.accessToken").doesNotExist()
			.jsonPath("$.refreshToken").doesNotExist();
	}

	@Test
	void pendingSignInIsStoredOnlyAsAHash() {
		AtLimit limit = freeUserAtTheLimit();
		StepVerifier.create(this.pendingSignIns.findById(limit.pendingSignIn())).verifyComplete();
		StepVerifier.create(this.pendingSignIns.findById(Hashes.sha256(limit.pendingSignIn())))
			.assertNext(pending -> assertThat(pending.userId()).isEqualTo(limit.userId()))
			.verifyComplete();
	}

	@Test
	void removingADeviceFinishesTheSignIn() {
		AtLimit limit = freeUserAtTheLimit();

		String body = complete(limit.pendingSignIn(), limit.deviceA()).expectStatus().isOk()
			.expectBody(String.class).returnResult().getResponseBody();
		assertThat((String) JsonPath.read(body, "$.accessToken")).isNotBlank();
		assertThat((String) JsonPath.read(body, "$.user.id")).isEqualTo(limit.userId());
		String deviceB = JsonPath.read(body, "$.device.id");
		assertThat(deviceB).isNotEqualTo(limit.deviceA());

		StepVerifier.create(this.devices.findById(limit.deviceA()))
			.assertNext(device -> assertThat(device.isActive()).isFalse())
			.verifyComplete();
		StepVerifier.create(this.devices.findById(deviceB))
			.assertNext(device -> assertThat(device.installId()).isEqualTo("install-b"))
			.verifyComplete();
		// Device A is told it was removed, so the app erases its accounts.
		this.client.post().uri("/v1/auth/refresh").bodyValue(Map.of("refreshToken", limit.refreshA())).exchange()
			.expectStatus().isForbidden().expectBody().jsonPath("$.type").isEqualTo("/problems/device-removed");
		// Device A's refresh tokens no longer work.
		StepVerifier.create(this.tokens.rotate(limit.refreshA()))
			.expectErrorMatches(error -> ApiException.is(error, ErrorCode.TOKEN_REUSED))
			.verify();
	}

	@Test
	void usedPendingSignInIs401() {
		AtLimit limit = freeUserAtTheLimit();
		complete(limit.pendingSignIn(), limit.deviceA()).expectStatus().isOk();

		complete(limit.pendingSignIn(), limit.deviceA()).expectStatus().isUnauthorized()
			.expectBody().jsonPath("$.type").isEqualTo("/problems/invalid-pending-sign-in");
	}

	@Test
	void expiredPendingSignInIs401() {
		String value = Hashes.randomToken();
		this.pendingSignIns.insert(new PendingSignIn(Hashes.sha256(value), Ids.newId(),
				new DeviceInfo("install-x", Platform.IOS, null, null, null), Instant.now().minusSeconds(1))).block();

		complete(value, Ids.newId()).expectStatus().isUnauthorized()
			.expectBody().jsonPath("$.type").isEqualTo("/problems/invalid-pending-sign-in");
	}

	@Test
	void deviceThatIsNotTheUsersIs404AndThePendingSignInStillWorks() {
		AtLimit limit = freeUserAtTheLimit();
		AtLimit someoneElse = freeUserAtTheLimit();

		complete(limit.pendingSignIn(), someoneElse.deviceA()).expectStatus().isNotFound()
			.expectBody().jsonPath("$.type").isEqualTo("/problems/device-not-found");
		StepVerifier.create(this.devices.findById(someoneElse.deviceA()))
			.assertNext(device -> assertThat(device.isActive()).isTrue())
			.verifyComplete();

		complete(limit.pendingSignIn(), limit.deviceA()).expectStatus().isOk();
	}

	@Test
	void missingFieldsAre400() {
		this.client.post().uri("/v1/auth/complete").header("X-Forwarded-For", randomIp())
			.bodyValue(Map.of("pendingSignIn", "x")).exchange().expectStatus().isBadRequest();
	}

	@Test
	void disabledUserCannotCompleteAndNoDeviceIsRemoved() {
		AtLimit limit = freeUserAtTheLimit();
		User user = this.users.findById(limit.userId()).block();
		this.users.save(user.withStatus(User.Status.DISABLED)).block();

		complete(limit.pendingSignIn(), limit.deviceA()).expectStatus().isForbidden()
			.expectBody()
			.jsonPath("$.type").isEqualTo("/problems/account-disabled")
			.jsonPath("$.accessToken").doesNotExist();
		StepVerifier.create(this.devices.findById(limit.deviceA()))
			.assertNext(device -> assertThat(device.isActive()).isTrue())
			.verifyComplete();
	}

}
