package app.dual.dual_license_server.admin;

import static app.dual.dual_license_server.auth.AuthTestSupport.appleToken;
import static app.dual.dual_license_server.auth.AuthTestSupport.device;
import static app.dual.dual_license_server.auth.AuthTestSupport.randomEmail;
import static app.dual.dual_license_server.auth.AuthTestSupport.randomIp;
import static org.assertj.core.api.Assertions.assertThat;

import java.security.KeyPairGenerator;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

import app.dual.dual_license_server.auth.AppleAuthClient;
import app.dual.dual_license_server.auth.AppleProperties;
import app.dual.dual_license_server.auth.AppleRevocation;
import app.dual.dual_license_server.auth.AppleTokenService;
import app.dual.dual_license_server.auth.AuthProperties;
import app.dual.dual_license_server.billing.FakeApple;
import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.user.Identity;
import app.dual.dual_license_server.user.SignInIdentity;
import app.dual.dual_license_server.user.User;

/** Apple refresh tokens: kept at sign-in, revoked on every deletion, and never in the way of either. */
@TestPropertySource(properties = { "app.auth.apple.audiences=app.dual.other,app.dual.test", "app.test-accounts.enabled=true",
		"app.apple.team-id=TEAM123456", "app.apple.key-id=KEY1234567", "app.apple.response-timeout=1s" })
@ExtendWith(OutputCaptureExtension.class)
class AppleRevocationTests extends AdminTestBase {

	private static final FakeApple APPLE = new FakeApple();

	@Autowired
	AppleTokenService appleTokens;

	@Autowired
	AuthProperties authProperties;

	@DynamicPropertySource
	static void apple(DynamicPropertyRegistry registry) throws Exception {
		KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
		generator.initialize(256);
		String key = Base64.getEncoder().encodeToString(generator.generateKeyPair().getPrivate().getEncoded());
		registry.add("app.apple.private-key", () -> key);
		registry.add("app.apple.base-url", APPLE::baseUrl);
	}

	@BeforeEach
	void reset() {
		APPLE.reset();
		this.mongo.remove(new Query(), AppleRevocation.class).block();
	}

	WebTestClient.ResponseSpec apple(String sub, String email, String intent, String code) {
		Map<String, Object> body = new HashMap<>(Map.of("idToken", appleToken(sub, email), "device", device("install-1"), "intent",
				intent, "displayName", "Apple User"));
		if (code != null) {
			body.put("appleAuthorizationCode", code);
		}
		return this.client.post().uri("/v1/auth/oauth/apple").header("X-Forwarded-For", randomIp()).bodyValue(body).exchange();
	}

	static AppUser user(WebTestClient.ResponseSpec response, String email) {
		String body = response.expectStatus().isOk().expectBody(String.class).returnResult().getResponseBody();
		return new AppUser(JsonPath.read(body, "$.user.id"), JsonPath.read(body, "$.device.id"), JsonPath.read(body, "$.accessToken"),
				email);
	}

	/** Signed up with Apple; the token is kept when {@code code} is given. */
	AppUser signUp(String sub, String email, String code) {
		return user(apple(sub, email, "SIGN_UP", code), email);
	}

	Identity identity(AppUser user) {
		return this.mongo.findOne(Query.query(Criteria.where("userId").is(user.userId())), Identity.class).block();
	}

	List<AppleRevocation> queued(AppUser user) {
		return this.mongo.find(Query.query(Criteria.where("userId").is(user.userId())), AppleRevocation.class).collectList().block();
	}

	User.Status status(AppUser user) {
		return this.mongo.findById(user.userId(), User.class).block().status();
	}

	/** Starts the deletion and checks the whole answer. */
	void startInApp(AppUser user, boolean appleNeeded) {
		this.client.post().uri("/v1/me/deletion/start").header("X-Forwarded-For", randomIp())
			.headers(h -> h.setBearerAuth(user.access())).exchange().expectStatus().isAccepted()
			.expectBody(Map.class).isEqualTo(Map.of("appleAuthorizationNeeded", appleNeeded));
	}

	WebTestClient.ResponseSpec deleteInApp(AppUser user, String appleCode) {
		startInApp(user, identity(user).appleRefreshTokenEnc() == null);
		Map<String, Object> body = new HashMap<>(Map.of("code", sender().lastCode(user.email())));
		if (appleCode != null) {
			body.put("appleAuthorizationCode", appleCode);
		}
		return this.client.post().uri("/v1/me/deletion/confirm").headers(h -> h.setBearerAuth(user.access())).bodyValue(body)
			.exchange();
	}

	void assertRevoked(String sub) {
		assertThat(APPLE.forms("/auth/revoke")).singleElement().satisfies(form -> assertThat(form)
			.containsEntry("token", "refresh-" + sub)
			.containsEntry("token_type_hint", "refresh_token")
			.containsEntry("client_id", "app.dual.test"));
	}

	@Test
	void keepsTheTokenEncryptedAtSignUpAndSignIn(CapturedOutput output) {
		String sub = "a-" + Ids.newId();
		AppUser created = signUp(sub, randomEmail(), FakeApple.code(sub));
		Identity kept = identity(created);
		assertThat(kept.appleClientId()).isEqualTo("app.dual.test");
		assertThat(kept.appleRefreshTokenEnc()).doesNotContain("refresh-");
		assertThat(this.cipher.decrypt(kept.appleRefreshTokenEnc())).isEqualTo("refresh-" + sub);

		// Someone who signed up before tokens were kept: the next sign-in with a code keeps one.
		String old = "a-" + Ids.newId();
		AppUser before = signUp(old, randomEmail(), null);
		assertThat(identity(before).appleRefreshTokenEnc()).isNull();
		apple(old, null, "SIGN_IN", FakeApple.code(old)).expectStatus().isOk();
		assertThat(this.cipher.decrypt(identity(before).appleRefreshTokenEnc())).isEqualTo("refresh-" + old);
		assertThat(output).doesNotContain("refresh-" + sub).doesNotContain(FakeApple.code(sub));
	}

	@Test
	void aCodeSentWithASignInThatFoundNoAccountWorksForTheSignUp() {
		String sub = "a-" + Ids.newId();
		String email = randomEmail();
		String notFound = apple(sub, email, "SIGN_IN", FakeApple.code(sub)).expectStatus().isNotFound().expectBody(String.class)
			.returnResult().getResponseBody();
		assertThat(APPLE.requests()).isEmpty();
		AppUser user = user(this.client.post().uri("/v1/auth/oauth/sign-up").header("X-Forwarded-For", randomIp())
			.bodyValue(Map.of("signUpToken", JsonPath.<String>read(notFound, "$.signUpToken"), "device", device("install-1"), "displayName",
					"Apple User", "appleAuthorizationCode", FakeApple.code(sub)))
			.exchange(), email);
		assertThat(this.cipher.decrypt(identity(user).appleRefreshTokenEnc())).isEqualTo("refresh-" + sub);
	}

	@Test
	void aFailedExchangeNeverFailsTheSignIn() {
		String sub = "a-" + Ids.newId();
		AppUser user = signUp(sub, randomEmail(), "bad-code");
		// A code of another Apple user is not kept either.
		apple(sub, null, "SIGN_IN", FakeApple.code("a-someone-else")).expectStatus().isOk();
		APPLE.staySilent("POST", "/auth/token");
		apple(sub, null, "SIGN_IN", FakeApple.code(sub)).expectStatus().isOk();
		assertThat(APPLE.forms("/auth/token")).hasSize(3);
		assertThat(identity(user).appleRefreshTokenEnc()).isNull();
	}

	@Test
	void deletingInTheAppRevokesTheToken() {
		String sub = "a-" + Ids.newId();
		AppUser user = signUp(sub, randomEmail(), FakeApple.code(sub));
		// A token is kept, so a code sent now isn't needed.
		deleteInApp(user, FakeApple.code(sub)).expectStatus().isNoContent();
		assertRevoked(sub);
		assertThat(APPLE.forms("/auth/token")).hasSize(1);
		assertThat(queued(user)).isEmpty();
		assertThat(identity(user)).isNull();
	}

	@Test
	void aCodeSentWithTheDeletionRevokesAnOlderSignIn() {
		String sub = "a-" + Ids.newId();
		AppUser user = signUp(sub, randomEmail(), null);
		deleteInApp(user, FakeApple.code(sub)).expectStatus().isNoContent();
		assertThat(APPLE.forms("/auth/token")).extracting(form -> form.get("client_id"))
			.containsExactly("app.dual.other", "app.dual.test");
		assertRevoked(sub);

		// A bad code, or another Apple user's, never stops the deletion.
		AppUser other = signUp("a-" + Ids.newId(), randomEmail(), null);
		APPLE.reset();
		deleteInApp(other, FakeApple.code("a-someone-else")).expectStatus().isNoContent();
		assertThat(status(other)).isEqualTo(User.Status.DELETED);
		assertThat(APPLE.forms("/auth/revoke")).isEmpty();
	}

	@Test
	void theDeletionStartSaysWhetherAnAppleCodeIsNeeded() {
		String sub = "a-" + Ids.newId();
		AppUser user = signUp(sub, randomEmail(), null);
		startInApp(user, true);
		apple(sub, null, "SIGN_IN", FakeApple.code(sub)).expectStatus().isOk();
		startInApp(user, false);
		startInApp(appUser(randomEmail()), false);
	}

	@Test
	void theWebsiteAndThejaAdminRevokeToo() {
		String sub = "a-" + Ids.newId();
		String email = randomEmail();
		signUp(sub, email, FakeApple.code(sub));
		this.client.post().uri("/v1/account-deletion/start").header("X-Forwarded-For", randomIp()).bodyValue(Map.of("email", email))
			.exchange().expectStatus().isAccepted();
		String verified = this.client.post().uri("/v1/account-deletion/verify").header("X-Forwarded-For", randomIp())
			.bodyValue(Map.of("email", email, "code", sender().lastCode(email))).exchange().expectStatus().isOk()
			.expectBody(String.class).returnResult().getResponseBody();
		this.client.post().uri("/v1/account-deletion/confirm").header("X-Forwarded-For", randomIp())
			.bodyValue(Map.of("deletionToken", JsonPath.<String>read(verified, "$.deletionToken"))).exchange()
			.expectStatus().is2xxSuccessful();
		assertRevoked(sub);

		APPLE.reset();
		String bySub = "a-" + Ids.newId();
		AppUser byStaff = signUp(bySub, randomEmail(), FakeApple.code(bySub));
		Signed owner = signedIn(StaffRole.OWNER);
		delete("/admin/v1/users/" + byStaff.userId(), owner, stepUp(nextCode(owner.secret()))).expectStatus().isNoContent();
		assertRevoked(bySub);
	}

	@Test
	void resettingTestAccountsRevokesToo() {
		String sub = "a-" + Ids.newId();
		AppUser user = signUp(sub, "testda-" + Ids.newId() + "@theja.in", FakeApple.code(sub));
		Signed owner = signedIn(StaffRole.OWNER);
		post("/admin/v1/test-accounts/reset", owner, stepUp(nextCode(owner.secret()))).expectStatus().isOk();
		assertThat(this.mongo.findById(user.userId(), User.class).block()).isNull();
		assertRevoked(sub);
		assertThat(queued(user)).isEmpty();
	}

	@Test
	void aFailedRevokeNeverStopsTheDeletionAndIsRetriedForAWeek() {
		String sub = "a-" + Ids.newId();
		AppUser user = signUp(sub, randomEmail(), FakeApple.code(sub));
		APPLE.fail("POST", "/auth/revoke", 500, "down");
		deleteInApp(user, null).expectStatus().isNoContent();
		assertThat(status(user)).isEqualTo(User.Status.DELETED);
		assertThat(identity(user)).isNull();
		assertThat(queued(user)).singleElement()
			.satisfies(kept -> assertThat(this.cipher.decrypt(kept.refreshTokenEnc())).isEqualTo("refresh-" + sub));

		this.appleTokens.retryRevocations().block();
		assertThat(queued(user)).hasSize(1);
		APPLE.reset();
		this.appleTokens.retryRevocations().block();
		assertRevoked(sub);
		assertThat(queued(user)).isEmpty();

		String lost = "a-" + Ids.newId();
		AppUser gone = signUp(lost, randomEmail(), FakeApple.code(lost));
		APPLE.dropConnection("POST", "/auth/revoke");
		deleteInApp(gone, null).expectStatus().isNoContent();
		this.mongo.updateFirst(Query.query(Criteria.where("userId").is(gone.userId())),
				Update.update("createdAt", CLOCK.instant().minus(Duration.ofDays(8))), AppleRevocation.class).block();
		APPLE.reset();
		this.appleTokens.retryRevocations().block();
		assertThat(queued(gone)).isEmpty();
		assertThat(APPLE.requests()).isEmpty();
	}

	@Test
	void whileOffAppleIsNeverCalled() {
		String sub = "a-" + Ids.newId();
		AppUser user = signUp(sub, randomEmail(), FakeApple.code(sub));
		APPLE.reset();
		AppleTokenService off = new AppleTokenService(
				new AppleAuthClient(new AppleProperties("", "", "", APPLE.baseUrl(), Duration.ofSeconds(1)), Clock.systemUTC()),
				this.authProperties, this.cipher, this.mongo, CLOCK);
		off.saveAtSignIn(new SignInIdentity(Identity.Provider.APPLE, sub, null, false, null, "app.dual.test"), FakeApple.code(sub)).block();
		assertThat(off.needsAuthorization(user.userId()).block()).isFalse();
		off.saveBeforeDeletion(user.userId(), FakeApple.code(sub)).block();
		off.queueRevocations(List.of(user.userId())).block();
		off.revokeQueued(List.of(user.userId())).block();
		off.retryRevocations().block();
		assertThat(APPLE.requests()).isEmpty();
	}

}
