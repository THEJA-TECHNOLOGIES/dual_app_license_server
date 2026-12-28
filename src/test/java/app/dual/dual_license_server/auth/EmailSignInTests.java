package app.dual.dual_license_server.auth;

import static app.dual.dual_license_server.auth.AuthTestSupport.device;
import static app.dual.dual_license_server.auth.AuthTestSupport.randomEmail;
import static app.dual.dual_license_server.auth.AuthTestSupport.randomIp;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.test.StepVerifier;

import app.dual.dual_license_server.TestcontainersConfiguration;
import app.dual.dual_license_server.notification.CapturingEmailSender;
import app.dual.dual_license_server.notification.EmailSender;
import app.dual.dual_license_server.common.Hashes;
import app.dual.dual_license_server.user.Identity.Provider;
import app.dual.dual_license_server.user.IdentityRepository;
import app.dual.dual_license_server.user.UserRepository;

/** The auth-email-code and rate-limiting scenarios, end to end over HTTP. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = { "app.trust-proxy=true",
		"app.auth.google.client-ids=test-client.apps.googleusercontent.com", "app.auth.apple.audiences=app.dual.test" })
@AutoConfigureWebTestClient
@Import(TestcontainersConfiguration.class)
class EmailSignInTests {

	@TestBean
	EmailSender emailSender;

	static EmailSender emailSender() {
		return new CapturingEmailSender();
	}

	@Autowired
	WebTestClient client;

	@Autowired
	OtpCodeRepository codes;

	@Autowired
	UserRepository users;

	@Autowired
	IdentityRepository identities;

	CapturingEmailSender sender() {
		return (CapturingEmailSender) this.emailSender;
	}

	/** Sign-up start: these tests mostly use fresh emails. */
	WebTestClient.ResponseSpec start(String email, String ip) {
		return start(email, "SIGN_UP", ip);
	}

	WebTestClient.ResponseSpec start(String email, String intent, String ip) {
		return this.client.post().uri("/v1/auth/email/start").header("X-Forwarded-For", ip)
			.bodyValue(Map.of("email", email, "intent", intent)).exchange();
	}

	/** Signs up a fresh email over HTTP and returns the new user's id. */
	String signUp(String email) {
		String ip = randomIp();
		start(email, "SIGN_UP", ip).expectStatus().isAccepted();
		String body = verify(email, sender().lastCode(email), "install-1", ip).expectStatus().isOk()
			.expectBody(String.class).returnResult().getResponseBody();
		return com.jayway.jsonpath.JsonPath.read(body, "$.user.id");
	}

	/** Sends a display name too; it is only used when the code is for sign-up. */
	WebTestClient.ResponseSpec verify(String email, String code, String installId, String ip) {
		return this.client.post().uri("/v1/auth/email/verify").header("X-Forwarded-For", ip)
			.bodyValue(Map.of("email", email, "code", code, "device", device(installId), "displayName", "Test User")).exchange();
	}

	@Test
	void validEmailReturns202AndSendsOneCode() {
		String email = randomEmail();
		start(email, randomIp()).expectStatus().isAccepted().expectBody().isEmpty();
		assertThat(sender().sentCount(email)).isEqualTo(1);
		assertThat(sender().lastCode(email)).matches("\\d{6}");
	}

	@Test
	void emailIsLowerCased() {
		String email = randomEmail();
		start(email.toUpperCase(), randomIp()).expectStatus().isAccepted();
		assertThat(sender().lastCode(email)).isNotNull();
	}

	@Test
	void malformedEmailIs400ProblemDetails() {
		start("not-an-email", randomIp()).expectStatus().isBadRequest()
			.expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
			.expectBody().jsonPath("$.status").isEqualTo(400);
	}

	@Test
	void sixthCodeRequestForOneEmailWithinAnHourIs429WithRetryAfter() {
		String email = randomEmail();
		String ip = randomIp();
		for (int i = 0; i < 5; i++) {
			start(email, ip).expectStatus().isAccepted();
		}
		start(email, ip).expectStatus().isEqualTo(429)
			.expectHeader().exists(HttpHeaders.RETRY_AFTER)
			.expectBody().jsonPath("$.type").isEqualTo("/problems/rate-limited");
	}

	@Test
	void ipFloodOf101EmailsIsRefusedOnThe101st() {
		String ip = randomIp();
		for (int i = 0; i < 100; i++) {
			start(randomEmail(), ip).expectStatus().isAccepted();
		}
		start(randomEmail(), ip).expectStatus().isEqualTo(429).expectHeader().exists(HttpHeaders.RETRY_AFTER);
	}

	@Test
	void storedCodeIsAHashNotTheCode() {
		String email = randomEmail();
		start(email, randomIp()).expectStatus().isAccepted();
		String code = sender().lastCode(email);

		StepVerifier.create(this.codes.findById(Hashes.sha256(email)))
			.assertNext(otp -> {
				assertThat(otp.codeHash()).isNotEqualTo(code).doesNotContain(code);
				assertThat(otp.attempts()).isZero();
			})
			.verifyComplete();
	}

	@Test
	void correctSignUpCodeForNewEmailCreatesUserAndEmailIdentityAndReturnsTokens() {
		String email = randomEmail();
		String ip = randomIp();
		start(email, ip).expectStatus().isAccepted();

		verify(email, sender().lastCode(email), "install-1", ip).expectStatus().isOk()
			.expectBody()
			.jsonPath("$.accessToken").isNotEmpty()
			.jsonPath("$.refreshToken").isNotEmpty()
			.jsonPath("$.accessTokenExpiresAt").isNotEmpty()
			.jsonPath("$.refreshTokenExpiresAt").isNotEmpty()
			.jsonPath("$.user.email").isEqualTo(email)
			.jsonPath("$.user.planCode").isEqualTo("free")
			.jsonPath("$.device.id").isNotEmpty();

		StepVerifier.create(this.users.findByEmail(email).flatMap(user -> this.identities
				.findByProviderAndSubject(Provider.EMAIL, email).map(identity -> identity.userId().equals(user.id()))))
			.expectNext(true)
			.verifyComplete();
	}

	@Test
	void wrongCodeIs401AndTheAttemptIsCounted() {
		String email = randomEmail();
		String ip = randomIp();
		start(email, ip).expectStatus().isAccepted();

		verify(email, wrong(sender().lastCode(email)), "install-1", ip).expectStatus().isUnauthorized()
			.expectBody().jsonPath("$.type").isEqualTo("/problems/invalid-code");
		StepVerifier.create(this.codes.findById(Hashes.sha256(email)).map(OtpCode::attempts)).expectNext(1).verifyComplete();
	}

	@Test
	void sixthAttemptIs429AndTheCodeIsDeleted() {
		String email = randomEmail();
		String ip = randomIp();
		start(email, ip).expectStatus().isAccepted();
		String code = sender().lastCode(email);

		for (int i = 0; i < 5; i++) {
			verify(email, wrong(code), "install-1", ip).expectStatus().isUnauthorized();
		}
		verify(email, code, "install-1", ip).expectStatus().isEqualTo(429)
			.expectBody().jsonPath("$.type").isEqualTo("/problems/too-many-attempts");
		StepVerifier.create(this.codes.findById(Hashes.sha256(email))).verifyComplete();
	}

	@Test
	void reusedCodeIs401() {
		String email = randomEmail();
		String ip = randomIp();
		start(email, ip).expectStatus().isAccepted();
		String code = sender().lastCode(email);

		verify(email, code, "install-1", ip).expectStatus().isOk();
		verify(email, code, "install-1", ip).expectStatus().isUnauthorized();
	}

	@Test
	void newCodeReplacesTheEarlierOne() {
		String email = randomEmail();
		String ip = randomIp();
		start(email, ip).expectStatus().isAccepted();
		String first = sender().lastCode(email);
		start(email, ip).expectStatus().isAccepted();
		String second = sender().lastCode(email);

		if (!first.equals(second)) {
			verify(email, first, "install-1", ip).expectStatus().isUnauthorized();
		}
		verify(email, second, "install-1", ip).expectStatus().isOk();
	}

	@Test
	void responsesNeverEchoTheCode() {
		String email = randomEmail();
		String ip = randomIp();
		start(email, ip).expectStatus().isAccepted();
		String code = sender().lastCode(email);

		String wrongBody = verify(email, wrong(code), "install-1", ip).expectBody(String.class).returnResult().getResponseBody();
		assertThat(wrongBody).doesNotContain(code).doesNotContain(wrong(code));
	}

	static String wrong(String code) {
		return code.equals("000000") ? "111111" : "000000";
	}

	// --- intent (change email-sign-up-intent)

	@Test
	void signInForAnEmailWithNoAccountIs404AndSendsNoCode() {
		String email = randomEmail();
		start(email, "SIGN_IN", randomIp()).expectStatus().isNotFound()
			.expectBody().jsonPath("$.type").isEqualTo("/problems/account-not-found");
		assertThat(sender().sentCount(email)).isZero();
		StepVerifier.create(this.codes.findById(Hashes.sha256(email))).verifyComplete();
	}

	@Test
	void signUpForAnEmailThatHasAnAccountIs409AndSendsNoCode() {
		String email = randomEmail();
		signUp(email);
		int sentBefore = sender().sentCount(email);

		start(email, "SIGN_UP", randomIp()).expectStatus().isEqualTo(409)
			.expectBody().jsonPath("$.type").isEqualTo("/problems/account-exists");
		assertThat(sender().sentCount(email)).isEqualTo(sentBefore);
		StepVerifier.create(this.codes.findById(Hashes.sha256(email))).verifyComplete();
	}

	@Test
	void signInForAnExistingAccountSendsACodeAndSignsIntoThatUser() {
		String email = randomEmail();
		String userId = signUp(email);
		String ip = randomIp();

		start(email, "SIGN_IN", ip).expectStatus().isAccepted();
		verify(email, sender().lastCode(email), "install-1", ip).expectStatus().isOk()
			.expectBody().jsonPath("$.user.id").isEqualTo(userId);
	}

	@Test
	void signUpForANewEmailSendsACodeStoresTheIntentAndCreatesTheUser() {
		String email = randomEmail();
		String ip = randomIp();
		start(email, "SIGN_UP", ip).expectStatus().isAccepted();
		StepVerifier.create(this.codes.findById(Hashes.sha256(email)).map(OtpCode::intent))
			.expectNext(SignInIntent.SIGN_UP)
			.verifyComplete();
		StepVerifier.create(this.users.findByEmail(email)).verifyComplete();

		verify(email, sender().lastCode(email), "install-1", ip).expectStatus().isOk();
		StepVerifier.create(this.users.findByEmail(email).map(user -> user.email())).expectNext(email).verifyComplete();
	}

	@Test
	void signInCodeNeverCreatesAUser() {
		String email = randomEmail();
		String userId = signUp(email);
		String ip = randomIp();
		start(email, "SIGN_IN", ip).expectStatus().isAccepted();
		StepVerifier.create(this.codes.findById(Hashes.sha256(email)).map(OtpCode::intent))
			.expectNext(SignInIntent.SIGN_IN)
			.verifyComplete();
		// The account disappears between start and verify.
		this.identities.findAll().filter(identity -> identity.userId().equals(userId))
			.flatMap(this.identities::delete).then(this.users.deleteById(userId)).block();

		verify(email, sender().lastCode(email), "install-1", ip).expectStatus().isNotFound()
			.expectBody()
			.jsonPath("$.type").isEqualTo("/problems/account-not-found")
			.jsonPath("$.accessToken").doesNotExist();
		StepVerifier.create(this.users.findByEmail(email)).verifyComplete();
	}

	@Test
	void rateLimitsApplyBeforeTheAccountLookup() {
		String email = randomEmail();
		String ip = randomIp();
		for (int i = 0; i < 5; i++) {
			start(email, "SIGN_IN", ip).expectStatus().isNotFound();
		}
		// Refused requests counted: the 6th is 429, not another 404.
		start(email, "SIGN_IN", ip).expectStatus().isEqualTo(429).expectHeader().exists(HttpHeaders.RETRY_AFTER);
		start(email, "SIGN_UP", ip).expectStatus().isEqualTo(429);
	}

	@Test
	void aTestAddressHasTheNormalLimitWhileTestAccountsAreOff() {
		String email = "testda-" + randomEmail().split("@")[0] + "@theja.in";
		for (int i = 0; i < 5; i++) {
			start(email, "SIGN_IN", randomIp()).expectStatus().isNotFound();
		}
		start(email, "SIGN_IN", randomIp()).expectStatus().isEqualTo(429);
	}

	@Test
	void missingOrUnknownIntentIs400() {
		this.client.post().uri("/v1/auth/email/start").header("X-Forwarded-For", randomIp())
			.bodyValue(Map.of("email", randomEmail())).exchange().expectStatus().isBadRequest();
		start(randomEmail(), "REGISTER", randomIp()).expectStatus().isBadRequest();
	}

	@Test
	void failedCodeEmailIs503AndStoresNoCode() {
		String email = randomEmail();
		((CapturingEmailSender) this.emailSender).failFor(email);

		this.client.post().uri("/v1/auth/email/start").header("X-Forwarded-For", randomIp())
			.bodyValue(Map.of("email", email, "intent", "SIGN_UP")).exchange()
			.expectStatus().isEqualTo(503)
			.expectBody()
			.jsonPath("$.type").isEqualTo("/problems/email-unavailable")
			.jsonPath("$.detail").value(detail -> assertThat(detail.toString()).doesNotContain(email));

		StepVerifier.create(this.codes.findById(app.dual.dual_license_server.common.Hashes.sha256(email))).verifyComplete();
		assertThat(((CapturingEmailSender) this.emailSender).sentCount(email)).isZero();
	}

	@Test
	void signUpWithoutANameIs400AndKeepsTheCode() {
		String email = randomEmail();
		String ip = randomIp();
		start(email, ip).expectStatus().isAccepted();
		String code = sender().lastCode(email);

		for (Map<String, Object> body : java.util.List.<Map<String, Object>>of(
				Map.of("email", email, "code", code, "device", device("install-1")),
				Map.of("email", email, "code", code, "device", device("install-1"), "displayName", "   "))) {
			this.client.post().uri("/v1/auth/email/verify").header("X-Forwarded-For", ip).bodyValue(body).exchange()
				.expectStatus().isBadRequest()
				.expectBody()
				.jsonPath("$.type").isEqualTo("about:blank")
				.jsonPath("$.errors[0].field").isEqualTo("displayName");
		}
		StepVerifier.create(this.codes.findById(Hashes.sha256(email)).map(OtpCode::attempts)).expectNext(0).verifyComplete();
		StepVerifier.create(this.users.findByEmail(email)).verifyComplete();

		verify(email, code, "install-1", ip).expectStatus().isOk();
	}

	@Test
	void signUpSavesTheNameTrimmed() {
		String email = randomEmail();
		String ip = randomIp();
		start(email, ip).expectStatus().isAccepted();
		this.client.post().uri("/v1/auth/email/verify").header("X-Forwarded-For", ip)
			.bodyValue(Map.of("email", email, "code", sender().lastCode(email), "device", device("install-1"),
					"displayName", "  Asha Rao  "))
			.exchange()
			.expectStatus().isOk()
			.expectBody().jsonPath("$.user.displayName").isEqualTo("Asha Rao");
		StepVerifier.create(this.users.findByEmail(email).map(user -> user.displayName())).expectNext("Asha Rao").verifyComplete();
	}

	@Test
	void signInIgnoresTheName() {
		String email = randomEmail();
		signUp(email);
		String ip = randomIp();
		start(email, "SIGN_IN", ip).expectStatus().isAccepted();
		this.client.post().uri("/v1/auth/email/verify").header("X-Forwarded-For", ip)
			.bodyValue(Map.of("email", email, "code", sender().lastCode(email), "device", device("install-1")))
			.exchange()
			.expectStatus().isOk()
			.expectBody().jsonPath("$.user.displayName").isEqualTo("Test User");
	}

}
