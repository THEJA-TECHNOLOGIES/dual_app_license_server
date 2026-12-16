package app.dual.dual_license_server.auth;

import static app.dual.dual_license_server.auth.AuthTestSupport.appleToken;
import static app.dual.dual_license_server.auth.AuthTestSupport.device;
import static app.dual.dual_license_server.auth.AuthTestSupport.googleToken;
import static app.dual.dual_license_server.auth.AuthTestSupport.randomEmail;
import static app.dual.dual_license_server.auth.AuthTestSupport.randomIp;
import static org.assertj.core.api.Assertions.assertThat;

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
import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.user.IdentityRepository;
import app.dual.dual_license_server.user.User;
import app.dual.dual_license_server.user.UserRepository;

/** The auth-social scenarios, with ID tokens signed by a local key that stands in for Google's and Apple's. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = { "app.trust-proxy=true",
		"app.auth.google.client-ids=test-client.apps.googleusercontent.com", "app.auth.apple.audiences=app.dual.test" })
@AutoConfigureWebTestClient
@Import(TestcontainersConfiguration.class)
class SocialSignInTests {

	@TestBean
	IdTokenDecoders idTokenDecoders;

	static IdTokenDecoders idTokenDecoders() {
		return AuthTestSupport.decoders();
	}

	@TestBean
	EmailSender emailSender;

	static EmailSender emailSender() {
		return new AuthTestSupport.CapturingEmailSender();
	}

	@Autowired
	WebTestClient client;

	@Autowired
	IdentityRepository identities;

	@Autowired
	UserRepository users;

	void disable(String userId) {
		User user = this.users.findById(userId).block();
		this.users.save(new User(user.id(), user.email(), User.Status.DISABLED, user.planCode(), user.createdAt(),
				user.lastSignInAt())).block();
	}

	WebTestClient.ResponseSpec google(String idToken, String installId) {
		return this.client.post().uri("/v1/auth/oauth/google").header("X-Forwarded-For", randomIp())
			.bodyValue(Map.of("idToken", idToken, "device", device(installId))).exchange();
	}

	WebTestClient.ResponseSpec apple(String idToken, String installId) {
		return this.client.post().uri("/v1/auth/oauth/apple").header("X-Forwarded-For", randomIp())
			.bodyValue(Map.of("idToken", idToken, "device", device(installId))).exchange();
	}

	static String userId(WebTestClient.ResponseSpec response) {
		String body = response.expectStatus().isOk().expectBody(String.class).returnResult().getResponseBody();
		return JsonPath.read(body, "$.user.id");
	}

	@Test
	void validGoogleTokenSignsIn() {
		String email = randomEmail();
		google(googleToken("g-" + Ids.newId(), email, true), "install-1").expectStatus().isOk()
			.expectBody()
			.jsonPath("$.accessToken").isNotEmpty()
			.jsonPath("$.user.email").isEqualTo(email);
	}

	@Test
	void wrongAudienceIs401InvalidIdToken() {
		String token = AuthTestSupport.token("https://accounts.google.com", "someone-elses-client", "g-" + Ids.newId(),
				randomEmail(), true, 600);
		google(token, "install-1").expectStatus().isUnauthorized()
			.expectBody().jsonPath("$.type").isEqualTo("/problems/invalid-id-token");
	}

	@Test
	void unverifiedGoogleEmailIsRefused() {
		google(googleToken("g-" + Ids.newId(), randomEmail(), false), "install-1").expectStatus().isUnauthorized()
			.expectBody().jsonPath("$.type").isEqualTo("/problems/invalid-id-token");
	}

	@Test
	void expiredOrWrongIssuerTokensAreRefused() {
		String expired = AuthTestSupport.token("https://accounts.google.com", AuthTestSupport.GOOGLE_CLIENT_ID,
				"g-" + Ids.newId(), randomEmail(), true, -3600);
		google(expired, "install-1").expectStatus().isUnauthorized();
		String appleIssuerOnGoogle = AuthTestSupport.token("https://appleid.apple.com", AuthTestSupport.GOOGLE_CLIENT_ID,
				"g-" + Ids.newId(), randomEmail(), true, 600);
		google(appleIssuerOnGoogle, "install-1").expectStatus().isUnauthorized();
	}

	@Test
	void garbageTokenIsRefusedWithoutEchoingIt() {
		String body = google("not.a.jwt", "install-1").expectStatus().isUnauthorized()
			.expectBody(String.class).returnResult().getResponseBody();
		assertThat(body).doesNotContain("not.a.jwt");
	}

	@Test
	void returningAppleUserWithoutEmailIsTheSameUser() {
		String sub = "a-" + Ids.newId();
		String first = userId(apple(appleToken(sub, randomEmail()), "install-1"));
		String again = userId(apple(appleToken(sub, null), "install-1"));
		assertThat(again).isEqualTo(first);
	}

	@Test
	void twoAppleUsersWhoHideTheirEmailAreTwoUsers() {
		String one = userId(apple(appleToken("a-" + Ids.newId(), null), "install-1"));
		String two = userId(apple(appleToken("a-" + Ids.newId(), null), "install-1"));
		assertThat(two).isNotEqualTo(one);
	}

	@Test
	void emailUserThenGoogleWithTheSameVerifiedEmailIsOneUser() {
		String email = randomEmail();
		String ip = randomIp();
		this.client.post().uri("/v1/auth/email/start").header("X-Forwarded-For", ip).bodyValue(Map.of("email", email, "intent", "SIGN_UP"))
			.exchange().expectStatus().isAccepted();
		String code = ((AuthTestSupport.CapturingEmailSender) this.emailSender).lastCode(email);
		String emailUser = userId(this.client.post().uri("/v1/auth/email/verify").header("X-Forwarded-For", ip)
			.bodyValue(Map.of("email", email, "code", code, "device", device("install-1"))).exchange());

		String googleUser = userId(google(googleToken("g-" + Ids.newId(), email, true), "install-1"));

		assertThat(googleUser).isEqualTo(emailUser);
		StepVerifier.create(this.identities.findAll().filter(identity -> identity.userId().equals(emailUser)).count())
			.expectNext(2L)
			.verifyComplete();
	}

	@Test
	void disabledUserCannotSignInWithGoogleOrAnEmailCode() {
		String sub = "g-" + Ids.newId();
		String email = randomEmail();
		disable(userId(google(googleToken(sub, email, true), "install-1")));

		google(googleToken(sub, email, true), "install-1").expectStatus().isForbidden()
			.expectBody()
			.jsonPath("$.type").isEqualTo("/problems/account-disabled")
			.jsonPath("$.accessToken").doesNotExist();

		String ip = randomIp();
		this.client.post().uri("/v1/auth/email/start").header("X-Forwarded-For", ip).bodyValue(Map.of("email", email, "intent", "SIGN_IN"))
			.exchange().expectStatus().isAccepted();
		String code = ((AuthTestSupport.CapturingEmailSender) this.emailSender).lastCode(email);
		this.client.post().uri("/v1/auth/email/verify").header("X-Forwarded-For", ip)
			.bodyValue(Map.of("email", email, "code", code, "device", device("install-1"))).exchange()
			.expectStatus().isForbidden()
			.expectBody().jsonPath("$.type").isEqualTo("/problems/account-disabled");
	}

	@Test
	void disabledAppleUserCannotSignIn() {
		String sub = "a-" + Ids.newId();
		disable(userId(apple(appleToken(sub, null), "install-1")));
		apple(appleToken(sub, null), "install-1").expectStatus().isForbidden();
	}

	@Test
	void perIpBudgetsAreSeparate() {
		String ip = randomIp();
		for (int i = 0; i < 100; i++) {
			this.client.post().uri("/v1/auth/email/start").header("X-Forwarded-For", ip)
				.bodyValue(Map.of("email", randomEmail(), "intent", "SIGN_UP")).exchange().expectStatus().isAccepted();
		}
		this.client.post().uri("/v1/auth/email/start").header("X-Forwarded-For", ip)
			.bodyValue(Map.of("email", randomEmail(), "intent", "SIGN_UP")).exchange().expectStatus().isEqualTo(429);

		// Code sends are used up; the other budgets for the same IP are untouched.
		this.client.post().uri("/v1/auth/oauth/google").header("X-Forwarded-For", ip)
			.bodyValue(Map.of("idToken", googleToken("g-" + Ids.newId(), randomEmail(), true), "device", device("i-1")))
			.exchange().expectStatus().isOk();
		this.client.post().uri("/v1/auth/oauth/apple").header("X-Forwarded-For", ip)
			.bodyValue(Map.of("idToken", appleToken("a-" + Ids.newId(), null), "device", device("i-1")))
			.exchange().expectStatus().isOk();
		this.client.post().uri("/v1/auth/email/verify").header("X-Forwarded-For", ip)
			.bodyValue(Map.of("email", randomEmail(), "code", "123456", "device", device("i-1")))
			.exchange().expectStatus().isUnauthorized(); // reached the code check, not 429
	}

}
