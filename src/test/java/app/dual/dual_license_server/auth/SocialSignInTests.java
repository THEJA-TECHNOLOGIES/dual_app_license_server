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
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import reactor.test.StepVerifier;

import app.dual.dual_license_server.TestcontainersConfiguration;
import app.dual.dual_license_server.notification.CapturingEmailSender;
import app.dual.dual_license_server.notification.EmailSender;
import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.user.IdentityRepository;
import app.dual.dual_license_server.common.Hashes;
import app.dual.dual_license_server.user.User;
import app.dual.dual_license_server.user.UserRepository;

/** The auth-social scenarios (both intents and the sign-up token), with ID tokens signed by a local key that stands in for Google's and Apple's. */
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
		return new CapturingEmailSender();
	}

	@Autowired
	WebTestClient client;

	@Autowired
	IdentityRepository identities;

	@Autowired
	UserRepository users;

	@Autowired
	SignUpTokenRepository signUpTokens;

	@Autowired
	ReactiveMongoTemplate mongo;

	void disable(String userId) {
		User user = this.users.findById(userId).block();
		this.users.save(user.withStatus(User.Status.DISABLED)).block();
	}

	WebTestClient.ResponseSpec google(String idToken, String installId, String intent) {
		return this.client.post().uri("/v1/auth/oauth/google").header("X-Forwarded-For", randomIp())
			.bodyValue(Map.of("idToken", idToken, "device", device(installId), "intent", intent)).exchange();
	}

	WebTestClient.ResponseSpec apple(String idToken, String installId, String intent) {
		return this.client.post().uri("/v1/auth/oauth/apple").header("X-Forwarded-For", randomIp())
			.bodyValue(Map.of("idToken", idToken, "device", device(installId), "intent", intent, "displayName", "Apple User"))
			.exchange();
	}

	WebTestClient.ResponseSpec socialSignUp(String signUpToken, String installId) {
		return this.client.post().uri("/v1/auth/oauth/sign-up").header("X-Forwarded-For", randomIp())
			.bodyValue(Map.of("signUpToken", signUpToken, "device", device(installId))).exchange();
	}

	static String userId(WebTestClient.ResponseSpec response) {
		String body = response.expectStatus().isOk().expectBody(String.class).returnResult().getResponseBody();
		return JsonPath.read(body, "$.user.id");
	}

	long usersWithEmail(String email) {
		return this.users.findAll().filter(user -> email.equals(user.email())).count().block();
	}

	@Test
	void googleSignUpCreatesTheAccountAndSignsIn() {
		String email = randomEmail();
		google(googleToken("g-" + Ids.newId(), email, true), "install-1", "SIGN_UP").expectStatus().isOk()
			.expectBody()
			.jsonPath("$.accessToken").isNotEmpty()
			.jsonPath("$.user.email").isEqualTo(email);
	}

	@Test
	void googleSignInAfterSignUpIsTheSameUser() {
		String sub = "g-" + Ids.newId();
		String email = randomEmail();
		String created = userId(google(googleToken(sub, email, true), "install-1", "SIGN_UP"));
		assertThat(userId(google(googleToken(sub, email, true), "install-1", "SIGN_IN"))).isEqualTo(created);
	}

	@Test
	void missingIntentIs400() {
		this.client.post().uri("/v1/auth/oauth/google").header("X-Forwarded-For", randomIp())
			.bodyValue(Map.of("idToken", googleToken("g-" + Ids.newId(), randomEmail(), true), "device", device("i")))
			.exchange()
			.expectStatus().isBadRequest()
			.expectBody().jsonPath("$.errors[0].field").isEqualTo("intent");
	}

	@Test
	void signInWithoutAnAccountIs404WithASignUpTokenAndWritesNoUser() {
		String sub = "g-" + Ids.newId();
		String email = randomEmail();
		String body = google(googleToken(sub, email, true), "install-1", "SIGN_IN").expectStatus().isNotFound()
			.expectBody(String.class).returnResult().getResponseBody();

		assertThat((String) JsonPath.read(body, "$.type")).isEqualTo("/problems/account-not-found");
		String token = JsonPath.read(body, "$.signUpToken");
		assertThat(token).isNotBlank();
		assertThat(usersWithEmail(email)).isZero();
		StepVerifier.create(this.identities.findByProviderAndSubject(app.dual.dual_license_server.user.Identity.Provider.GOOGLE, sub))
			.verifyComplete();
		// Stored hashed only.
		StepVerifier.create(this.signUpTokens.findById(Hashes.sha256(token)))
			.assertNext(stored -> {
				assertThat(stored.subject()).isEqualTo(sub);
				assertThat(stored.email()).isEqualTo(email);
			})
			.verifyComplete();
		StepVerifier.create(this.signUpTokens.findById(token)).verifyComplete();
	}

	@Test
	void signUpTokenCreatesTheAccountOnceThen401() {
		String sub = "g-" + Ids.newId();
		String email = randomEmail();
		String body = google(googleToken(sub, email, true), "install-1", "SIGN_IN").expectStatus().isNotFound()
			.expectBody(String.class).returnResult().getResponseBody();
		String token = JsonPath.read(body, "$.signUpToken");

		String created = userId(socialSignUp(token, "install-1"));
		assertThat(userId(google(googleToken(sub, email, true), "install-1", "SIGN_IN"))).isEqualTo(created);

		socialSignUp(token, "install-1").expectStatus().isUnauthorized()
			.expectBody().jsonPath("$.type").isEqualTo("/problems/invalid-sign-up-token");
		assertThat(usersWithEmail(email)).isEqualTo(1);
	}

	@Test
	void unknownOrExpiredSignUpTokenIs401() {
		socialSignUp("not-a-token", "install-1").expectStatus().isUnauthorized()
			.expectBody().jsonPath("$.type").isEqualTo("/problems/invalid-sign-up-token");

		String value = "expired-" + Ids.newId();
		this.signUpTokens.insert(new SignUpToken(Hashes.sha256(value), app.dual.dual_license_server.user.Identity.Provider.GOOGLE,
				"g-" + Ids.newId(), randomEmail(), null, java.time.Instant.now().minusSeconds(1))).block();
		socialSignUp(value, "install-1").expectStatus().isUnauthorized();
	}

	@Test
	void signUpForAnExistingAccountIs409() {
		String sub = "g-" + Ids.newId();
		String email = randomEmail();
		google(googleToken(sub, email, true), "install-1", "SIGN_UP").expectStatus().isOk();

		google(googleToken(sub, email, true), "install-1", "SIGN_UP").expectStatus().isEqualTo(409)
			.expectBody()
			.jsonPath("$.type").isEqualTo("/problems/account-exists")
			.jsonPath("$.accessToken").doesNotExist();
		// Another provider with the same verified email is the same account too.
		apple(appleToken("a-" + Ids.newId(), email), "install-1", "SIGN_UP").expectStatus().isEqualTo(409);
	}

	@Test
	void firstAppleSignUpWithoutEmailIs422AndCreatesNothing() {
		String sub = "a-" + Ids.newId();
		apple(appleToken(sub, null), "install-1", "SIGN_UP").expectStatus().isEqualTo(422)
			.expectBody().jsonPath("$.type").isEqualTo("/problems/email-required");
		StepVerifier.create(this.identities.findByProviderAndSubject(app.dual.dual_license_server.user.Identity.Provider.APPLE, sub))
			.verifyComplete();
	}

	@Test
	void appleSignInWithoutEmailAndNoAccountIs404WithoutASignUpToken() {
		apple(appleToken("a-" + Ids.newId(), null), "install-1", "SIGN_IN").expectStatus().isNotFound()
			.expectBody()
			.jsonPath("$.type").isEqualTo("/problems/account-not-found")
			.jsonPath("$.signUpToken").doesNotExist();
	}

	@Test
	void wrongAudienceIs401InvalidIdToken() {
		String token = AuthTestSupport.token("https://accounts.google.com", "someone-elses-client", "g-" + Ids.newId(),
				randomEmail(), true, 600);
		google(token, "install-1", "SIGN_IN").expectStatus().isUnauthorized()
			.expectBody().jsonPath("$.type").isEqualTo("/problems/invalid-id-token");
	}

	@Test
	void unverifiedGoogleEmailIsRefused() {
		google(googleToken("g-" + Ids.newId(), randomEmail(), false), "install-1", "SIGN_UP").expectStatus().isUnauthorized()
			.expectBody().jsonPath("$.type").isEqualTo("/problems/invalid-id-token");
	}

	@Test
	void expiredOrWrongIssuerTokensAreRefused() {
		String expired = AuthTestSupport.token("https://accounts.google.com", AuthTestSupport.GOOGLE_CLIENT_ID,
				"g-" + Ids.newId(), randomEmail(), true, -3600);
		google(expired, "install-1", "SIGN_IN").expectStatus().isUnauthorized();
		String appleIssuerOnGoogle = AuthTestSupport.token("https://appleid.apple.com", AuthTestSupport.GOOGLE_CLIENT_ID,
				"g-" + Ids.newId(), randomEmail(), true, 600);
		google(appleIssuerOnGoogle, "install-1", "SIGN_IN").expectStatus().isUnauthorized();
	}

	@Test
	void garbageTokenIsRefusedWithoutEchoingIt() {
		String body = google("not.a.jwt", "install-1", "SIGN_IN").expectStatus().isUnauthorized()
			.expectBody(String.class).returnResult().getResponseBody();
		assertThat(body).doesNotContain("not.a.jwt");
	}

	@Test
	void returningAppleUserWithoutEmailIsTheSameUser() {
		String sub = "a-" + Ids.newId();
		String first = userId(apple(appleToken(sub, randomEmail()), "install-1", "SIGN_UP"));
		String again = userId(apple(appleToken(sub, null), "install-1", "SIGN_IN"));
		assertThat(again).isEqualTo(first);
	}

	@Test
	void emailUserThenGoogleSignInWithTheSameVerifiedEmailIsOneUser() {
		String email = randomEmail();
		String ip = randomIp();
		this.client.post().uri("/v1/auth/email/start").header("X-Forwarded-For", ip).bodyValue(Map.of("email", email, "intent", "SIGN_UP"))
			.exchange().expectStatus().isAccepted();
		String code = ((CapturingEmailSender) this.emailSender).lastCode(email);
		String emailUser = userId(this.client.post().uri("/v1/auth/email/verify").header("X-Forwarded-For", ip)
			.bodyValue(Map.of("email", email, "code", code, "device", device("install-1"), "displayName", "Test User")).exchange());

		String googleUser = userId(google(googleToken("g-" + Ids.newId(), email, true), "install-1", "SIGN_IN"));

		assertThat(googleUser).isEqualTo(emailUser);
		StepVerifier.create(this.identities.findAll().filter(identity -> identity.userId().equals(emailUser)).count())
			.expectNext(2L)
			.verifyComplete();
	}

	@Test
	void disabledUserCannotSignInWithGoogleOrAnEmailCode() {
		String sub = "g-" + Ids.newId();
		String email = randomEmail();
		disable(userId(google(googleToken(sub, email, true), "install-1", "SIGN_UP")));

		google(googleToken(sub, email, true), "install-1", "SIGN_IN").expectStatus().isForbidden()
			.expectBody()
			.jsonPath("$.type").isEqualTo("/problems/account-disabled")
			.jsonPath("$.accessToken").doesNotExist();

		String ip = randomIp();
		this.client.post().uri("/v1/auth/email/start").header("X-Forwarded-For", ip).bodyValue(Map.of("email", email, "intent", "SIGN_IN"))
			.exchange().expectStatus().isAccepted();
		String code = ((CapturingEmailSender) this.emailSender).lastCode(email);
		this.client.post().uri("/v1/auth/email/verify").header("X-Forwarded-For", ip)
			.bodyValue(Map.of("email", email, "code", code, "device", device("install-1"))).exchange()
			.expectStatus().isForbidden()
			.expectBody().jsonPath("$.type").isEqualTo("/problems/account-disabled");
	}

	@Test
	void disabledAppleUserCannotSignIn() {
		String sub = "a-" + Ids.newId();
		disable(userId(apple(appleToken(sub, randomEmail()), "install-1", "SIGN_UP")));
		apple(appleToken(sub, null), "install-1", "SIGN_IN").expectStatus().isForbidden();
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
			.bodyValue(Map.of("idToken", googleToken("g-" + Ids.newId(), randomEmail(), true), "device", device("i-1"), "intent", "SIGN_UP"))
			.exchange().expectStatus().isOk();
		this.client.post().uri("/v1/auth/oauth/apple").header("X-Forwarded-For", ip)
			.bodyValue(Map.of("idToken", appleToken("a-" + Ids.newId(), randomEmail()), "device", device("i-1"), "intent", "SIGN_UP",
					"displayName", "Apple User"))
			.exchange().expectStatus().isOk();
		this.client.post().uri("/v1/auth/email/verify").header("X-Forwarded-For", ip)
			.bodyValue(Map.of("email", randomEmail(), "code", "123456", "device", device("i-1")))
			.exchange().expectStatus().isUnauthorized(); // reached the code check, not 429
	}

	WebTestClient.ResponseSpec googleWithName(String idToken, String displayName) {
		return this.client.post().uri("/v1/auth/oauth/google").header("X-Forwarded-For", randomIp())
			.bodyValue(Map.of("idToken", idToken, "device", device("install-1"), "intent", "SIGN_UP", "displayName", displayName))
			.exchange();
	}

	static String googleTokenWithoutName(String sub, String email) {
		return AuthTestSupport.token("https://accounts.google.com", AuthTestSupport.GOOGLE_CLIENT_ID, sub, email, true, 600);
	}

	@Test
	void socialSignUpUsesTheRequestNameThenGooglesName() {
		googleWithName(googleToken("g-" + Ids.newId(), randomEmail(), true), " Picked Name ").expectStatus().isOk()
			.expectBody().jsonPath("$.user.displayName").isEqualTo("Picked Name");
		google(googleToken("g-" + Ids.newId(), randomEmail(), true), "install-1", "SIGN_UP").expectStatus().isOk()
			.expectBody().jsonPath("$.user.displayName").isEqualTo(AuthTestSupport.GOOGLE_NAME);
	}

	@Test
	void socialSignUpWithoutAnyNameIs400AndCreatesNothing() {
		String email = randomEmail();
		google(googleTokenWithoutName("g-" + Ids.newId(), email), "install-1", "SIGN_UP").expectStatus().isBadRequest()
			.expectBody().jsonPath("$.errors[0].field").isEqualTo("displayName");
		assertThat(usersWithEmail(email)).isZero();
	}

	@Test
	void signUpTokenKeepsGooglesNameAndA400LeavesTheTokenUsable() {
		String body = google(googleToken("g-" + Ids.newId(), randomEmail(), true), "install-1", "SIGN_IN")
			.expectStatus().isNotFound().expectBody(String.class).returnResult().getResponseBody();
		socialSignUp(JsonPath.read(body, "$.signUpToken"), "install-1").expectStatus().isOk()
			.expectBody().jsonPath("$.user.displayName").isEqualTo(AuthTestSupport.GOOGLE_NAME);

		String noName = google(googleTokenWithoutName("g-" + Ids.newId(), randomEmail()), "install-1", "SIGN_IN")
			.expectStatus().isNotFound().expectBody(String.class).returnResult().getResponseBody();
		String token = JsonPath.read(noName, "$.signUpToken");
		socialSignUp(token, "install-1").expectStatus().isBadRequest()
			.expectBody().jsonPath("$.errors[0].field").isEqualTo("displayName");
		this.client.post().uri("/v1/auth/oauth/sign-up").header("X-Forwarded-For", randomIp())
			.bodyValue(Map.of("signUpToken", token, "device", device("install-1"), "displayName", "Late Name")).exchange()
			.expectStatus().isOk()
			.expectBody().jsonPath("$.user.displayName").isEqualTo("Late Name");
	}

}
