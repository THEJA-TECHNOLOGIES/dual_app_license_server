package app.dual.dual_license_server.auth;

import static app.dual.dual_license_server.auth.AuthTestSupport.device;
import static app.dual.dual_license_server.auth.AuthTestSupport.googleToken;
import static app.dual.dual_license_server.auth.AuthTestSupport.randomEmail;
import static app.dual.dual_license_server.auth.AuthTestSupport.randomIp;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.reactive.server.WebTestClient;

import app.dual.dual_license_server.TestcontainersConfiguration;
import app.dual.dual_license_server.notification.CapturingEmailSender;
import app.dual.dual_license_server.notification.EmailSender;
import app.dual.dual_license_server.common.Hashes;
import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.common.security.RefreshTokenRepository;
import app.dual.dual_license_server.user.User;
import app.dual.dual_license_server.user.UserRepository;

/** Section 5: refresh, logout, /v1/me and /v1/devices over HTTP. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = { "app.trust-proxy=true",
		"app.auth.google.client-ids=test-client.apps.googleusercontent.com", "app.auth.apple.audiences=app.dual.test",
		"app.plans.free.max-devices=2" })
@AutoConfigureWebTestClient
@Import(TestcontainersConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class EndpointTests {

	@TestBean
	IdTokenDecoders idTokenDecoders;

	static IdTokenDecoders idTokenDecoders() {
		return AuthTestSupport.decoders();
	}

	@TestBean
	EmailSender emailSender;

	static EmailSender emailSender() {
		return new CapturingEmailSender();
	}

	@Autowired
	WebTestClient client;

	@Autowired
	UserRepository users;

	@Autowired
	RefreshTokenRepository refreshTokens;

	/** A signed-in session: the parsed sign-in response. */
	record Session(String userId, String email, String deviceId, String access, String refresh) {

		static Session of(String body) {
			return new Session(JsonPath.read(body, "$.user.id"), JsonPath.read(body, "$.user.email"),
					JsonPath.read(body, "$.device.id"), JsonPath.read(body, "$.accessToken"),
					JsonPath.read(body, "$.refreshToken"));
		}

	}

	/** Google subjects already signed up in this test: the first sign-in of a subject signs up. */
	final java.util.Set<String> signedUp = new java.util.HashSet<>();

	Session signIn(String sub, String email, String installId) {
		String intent = this.signedUp.add(sub) ? "SIGN_UP" : "SIGN_IN";
		return Session.of(this.client.post().uri("/v1/auth/oauth/google").header("X-Forwarded-For", randomIp())
			.bodyValue(Map.of("idToken", googleToken(sub, email, true), "device", device(installId), "intent", intent))
			.exchange().expectStatus().isOk().expectBody(String.class).returnResult().getResponseBody());
	}

	Session signIn() {
		return signIn("g-" + Ids.newId(), randomEmail(), "install-a");
	}

	WebTestClient.ResponseSpec refresh(String refreshToken) {
		return this.client.post().uri("/v1/auth/refresh").bodyValue(Map.of("refreshToken", refreshToken)).exchange();
	}

	WebTestClient.ResponseSpec get(String uri, String access) {
		return this.client.get().uri(uri).headers(h -> h.setBearerAuth(access)).exchange();
	}

	// --- refresh and logout

	@Test
	void normalRefreshReturnsANewPairAndTheOldTokenStopsWorking() {
		Session s = signIn();
		String body = refresh(s.refresh()).expectStatus().isOk().expectBody(String.class).returnResult().getResponseBody();
		Session next = Session.of(body);
		assertThat(next.refresh()).isNotEqualTo(s.refresh());
		assertThat(next.deviceId()).isEqualTo(s.deviceId());
		get("/v1/me", next.access()).expectStatus().isOk();
	}

	@Test
	void reusedRefreshTokenIs401TokenReusedAndKillsTheNewestToken() {
		Session s = signIn();
		Session next = Session.of(refresh(s.refresh()).expectBody(String.class).returnResult().getResponseBody());

		refresh(s.refresh()).expectStatus().isUnauthorized()
			.expectBody().jsonPath("$.type").isEqualTo("/problems/token-reused");
		refresh(next.refresh()).expectStatus().isUnauthorized();
	}

	@Test
	void unknownRefreshTokenIs401AndMissingIs400() {
		refresh("no-such-token").expectStatus().isUnauthorized()
			.expectBody().jsonPath("$.type").isEqualTo("/problems/invalid-refresh-token");
		this.client.post().uri("/v1/auth/refresh").bodyValue(Map.of()).exchange().expectStatus().isBadRequest();
	}

	@Test
	void refreshByADisabledUserIs403AndIssuesNothing() {
		Session s = signIn();
		disable(s.userId());
		long before = this.refreshTokens.findAll().filter(t -> t.userId().equals(s.userId())).count().block();

		refresh(s.refresh()).expectStatus().isForbidden()
			.expectBody()
			.jsonPath("$.type").isEqualTo("/problems/account-disabled")
			.jsonPath("$.accessToken").doesNotExist()
			.jsonPath("$.refreshToken").doesNotExist();

		// Checked before rotation: no replacement token, and the posted one is not used up.
		assertThat(this.refreshTokens.findAll().filter(t -> t.userId().equals(s.userId())).count().block())
			.isEqualTo(before);
		assertThat(this.refreshTokens.findByTokenHash(Hashes.sha256(s.refresh())).block().usedAt()).isNull();
	}

	@Test
	void afterLogoutTheRefreshAndAccessTokensAre401() {
		Session s = signIn();
		logout(s.access()).expectStatus().isNoContent();
		refresh(s.refresh()).expectStatus().isUnauthorized();
		get("/v1/me", s.access()).expectStatus().isUnauthorized();
	}

	@Test
	void logoutFreesTheDeviceSlot() {
		// This class allows 2 devices on Free; fill both, log one out, then a third install fits.
		String sub = "g-" + Ids.newId();
		String email = randomEmail();
		Session a = signIn(sub, email, "install-a");
		Session b = signIn(sub, email, "install-b");
		this.client.post().uri("/v1/auth/oauth/google").header("X-Forwarded-For", randomIp())
			.bodyValue(Map.of("idToken", googleToken(sub, email, true), "device", device("install-c"), "intent", "SIGN_IN"))
			.exchange().expectStatus().isEqualTo(409);

		logout(a.access()).expectStatus().isNoContent();

		get("/v1/devices", b.access()).expectStatus().isOk()
			.expectBody().jsonPath("$.length()").isEqualTo(1).jsonPath("$[0].id").isEqualTo(b.deviceId());
		signIn(sub, email, "install-c");
	}

	WebTestClient.ResponseSpec logout(String access) {
		return this.client.post().uri("/v1/auth/logout").headers(h -> h.setBearerAuth(access)).exchange();
	}

	@Test
	void logoutNeedsAnAccessToken() {
		this.client.post().uri("/v1/auth/logout").exchange().expectStatus().isUnauthorized();
	}

	// --- /v1/me

	@Test
	void meWithAValidTokenReturnsIdEmailAndPlan() {
		Session s = signIn();
		get("/v1/me", s.access()).expectStatus().isOk()
			.expectBody()
			.jsonPath("$.id").isEqualTo(s.userId())
			.jsonPath("$.email").isEqualTo(s.email())
			.jsonPath("$.planCode").isEqualTo("free")
			.jsonPath("$.displayName").isEqualTo(AuthTestSupport.GOOGLE_NAME)
			.jsonPath("$.edition").isEqualTo("PERSONAL")
			.jsonPath("$.limits.linkedAccounts").isEqualTo(2)
			.jsonPath("$.limits.devices").isEqualTo(2) // this class sets app.plans.free.max-devices=2
			.jsonPath("$.limits.desktop").isEqualTo(true)
			.jsonPath("$.limits.sync").isEqualTo(true)
			.jsonPath("$.limits.loginSync").isEqualTo(false);
	}

	@Test
	void meWithAnUnknownPlanCodeShowsFreeLimits() {
		Session s = signIn();
		this.users.save(this.users.findById(s.userId()).block().withPlanCode("gold")).block();
		get("/v1/me", s.access()).expectStatus().isOk()
			.expectBody()
			.jsonPath("$.planCode").isEqualTo("gold")
			.jsonPath("$.limits.linkedAccounts").isEqualTo(2)
			.jsonPath("$.limits.devices").isEqualTo(2) // this class sets app.plans.free.max-devices=2
			.jsonPath("$.limits.loginSync").isEqualTo(false);
	}

	@Test
	void signUpAccessTokenHasEditionPersonal() throws Exception {
		Session s = signIn();
		assertThat(com.nimbusds.jwt.SignedJWT.parse(s.access()).getJWTClaimsSet().getStringClaim("ed")).isEqualTo("PERSONAL");
	}

	WebTestClient.ResponseSpec patchMe(String access, Object body) {
		return this.client.patch().uri("/v1/me").headers(h -> h.setBearerAuth(access)).bodyValue(body).exchange();
	}

	@Test
	void patchMeSavesTheTrimmedName() {
		Session s = signIn();
		patchMe(s.access(), Map.of("displayName", "  New Name ")).expectStatus().isOk()
			.expectBody().jsonPath("$.displayName").isEqualTo("New Name").jsonPath("$.id").isEqualTo(s.userId());
		get("/v1/me", s.access()).expectStatus().isOk().expectBody().jsonPath("$.displayName").isEqualTo("New Name");
	}

	@Test
	void patchMeRejectsBadNamesAndChangesNothing() {
		Session s = signIn();
		for (Object body : java.util.List.of(Map.of("displayName", "  "), Map.of(), Map.of("displayName", "x".repeat(81)))) {
			patchMe(s.access(), body).expectStatus().isBadRequest()
				.expectBody()
				.jsonPath("$.type").isEqualTo("about:blank")
				.jsonPath("$.errors[0].field").isEqualTo("displayName");
		}
		patchMe(s.access(), Map.of("displayName", "x".repeat(80))).expectStatus().isOk();
		get("/v1/me", s.access()).expectBody().jsonPath("$.displayName").isEqualTo("x".repeat(80));
	}

	@Test
	void patchMeNeedsAToken() {
		this.client.patch().uri("/v1/me").bodyValue(Map.of("displayName", "Name")).exchange().expectStatus().isUnauthorized();
	}

	@Test
	void meWithoutATokenIs401ProblemDetails() {
		this.client.get().uri("/v1/me").exchange().expectStatus().isUnauthorized()
			.expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
	}

	// --- /v1/devices

	@Test
	void listShowsTheUsersActiveDevicesAndMarksTheCurrentOne() {
		String sub = "g-" + Ids.newId();
		String email = randomEmail();
		Session a = signIn(sub, email, "install-a");
		Session b = signIn(sub, email, "install-b");

		get("/v1/devices", b.access()).expectStatus().isOk()
			.expectBody()
			.jsonPath("$.length()").isEqualTo(2)
			.jsonPath("$[0].id").isEqualTo(a.deviceId())
			.jsonPath("$[0].current").isEqualTo(false)
			.jsonPath("$[0].osVersion").isEqualTo("15")
			.jsonPath("$[1].id").isEqualTo(b.deviceId())
			.jsonPath("$[1].current").isEqualTo(true)
			.jsonPath("$[0].platform").isEqualTo("ANDROID");
	}

	@Test
	void removingAnotherDeviceDropsItFromTheListAndItsTokensStopWorking() {
		String sub = "g-" + Ids.newId();
		String email = randomEmail();
		Session a = signIn(sub, email, "install-a");
		Session b = signIn(sub, email, "install-b");

		this.client.delete().uri("/v1/devices/{id}", a.deviceId()).headers(h -> h.setBearerAuth(b.access())).exchange()
			.expectStatus().isNoContent();

		get("/v1/devices", b.access()).expectStatus().isOk()
			.expectBody().jsonPath("$.length()").isEqualTo(1).jsonPath("$[0].id").isEqualTo(b.deviceId());
		get("/v1/me", a.access()).expectStatus().isUnauthorized();
		refresh(a.refresh()).expectStatus().isForbidden()
			.expectBody().jsonPath("$.type").isEqualTo("/problems/device-removed");
	}

	@Test
	void removedDeviceIsToldOnRefreshAndLicenseUntilItSignsInAgain() {
		String sub = "g-" + Ids.newId();
		String email = randomEmail();
		Session a = signIn(sub, email, "install-a");
		Session b = signIn(sub, email, "install-b");
		this.client.delete().uri("/v1/devices/{id}", a.deviceId()).headers(h -> h.setBearerAuth(b.access())).exchange()
			.expectStatus().isNoContent();

		refresh(a.refresh()).expectStatus().isForbidden().expectBody()
			.jsonPath("$.type").isEqualTo("/problems/device-removed")
			.jsonPath("$.title").isEqualTo("Device removed");
		license(a.access()).expectStatus().isForbidden()
			.expectBody().jsonPath("$.type").isEqualTo("/problems/device-removed");
		get("/v1/devices", a.access()).expectStatus().isUnauthorized();

		Session back = signIn(sub, email, "install-a");
		license(back.access()).expectStatus().isOk();
		refresh(back.refresh()).expectStatus().isOk();
	}

	@Test
	void removingTheCallingDeviceIsASignOutNotARemoval() {
		Session a = signIn("g-" + Ids.newId(), randomEmail(), "install-a");
		this.client.delete().uri("/v1/devices/{id}", a.deviceId()).headers(h -> h.setBearerAuth(a.access())).exchange()
			.expectStatus().isNoContent();
		refresh(a.refresh()).expectStatus().isUnauthorized();
		license(a.access()).expectStatus().isUnauthorized();
	}

	WebTestClient.ResponseSpec license(String access) {
		return this.client.post().uri("/v1/licenses").headers(h -> h.setBearerAuth(access)).exchange();
	}

	@Test
	void removingSomeoneElsesDeviceIs404() {
		Session mine = signIn();
		Session theirs = signIn();

		this.client.delete().uri("/v1/devices/{id}", theirs.deviceId()).headers(h -> h.setBearerAuth(mine.access()))
			.exchange().expectStatus().isNotFound()
			.expectBody().jsonPath("$.type").isEqualTo("/problems/device-not-found");
		get("/v1/me", theirs.access()).expectStatus().isOk();
	}

	// --- 5.3: no code or token in logs or error responses

	@Test
	void codesAndTokensNeverAppearInLogsOrErrorResponses(CapturedOutput output) {
		String email = randomEmail();
		String ip = randomIp();
		this.client.post().uri("/v1/auth/email/start").header("X-Forwarded-For", ip).bodyValue(Map.of("email", email, "intent", "SIGN_UP"))
			.exchange().expectStatus().isAccepted();
		String code = ((CapturingEmailSender) this.emailSender).lastCode(email);
		String wrong = code.equals("000000") ? "111111" : "000000";
		String wrongBody = this.client.post().uri("/v1/auth/email/verify").header("X-Forwarded-For", ip)
			.bodyValue(Map.of("email", email, "code", wrong, "device", device("i"))).exchange()
			.expectStatus().isUnauthorized().expectBody(String.class).returnResult().getResponseBody();
		Session s = Session.of(this.client.post().uri("/v1/auth/email/verify").header("X-Forwarded-For", ip)
			.bodyValue(Map.of("email", email, "code", code, "device", device("i"), "displayName", "Test User")).exchange()
			.expectStatus().isOk().expectBody(String.class).returnResult().getResponseBody());
		refresh(s.refresh()).expectStatus().isOk();
		String reuseBody = refresh(s.refresh()).expectStatus().isUnauthorized()
			.expectBody(String.class).returnResult().getResponseBody();
		String badToken = googleToken("g-x", email, false);
		String badIdBody = this.client.post().uri("/v1/auth/oauth/google").header("X-Forwarded-For", ip)
			.bodyValue(Map.of("idToken", badToken, "device", device("i"), "intent", "SIGN_IN")).exchange()
			.expectStatus().isUnauthorized().expectBody(String.class).returnResult().getResponseBody();

		assertThat(wrongBody).doesNotContain(wrong);
		assertThat(reuseBody).doesNotContain(s.refresh());
		assertThat(badIdBody).doesNotContain(badToken);
		assertThat(output.getAll()).doesNotContain(code, s.refresh(), s.access(), badToken);
	}

	void disable(String userId) {
		User user = this.users.findById(userId).block();
		this.users.save(user.withStatus(User.Status.DISABLED)).block();
	}

}
