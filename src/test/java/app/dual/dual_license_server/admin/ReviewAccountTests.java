package app.dual.dual_license_server.admin;

import static app.dual.dual_license_server.auth.AuthTestSupport.device;
import static app.dual.dual_license_server.auth.AuthTestSupport.randomEmail;
import static app.dual.dual_license_server.auth.AuthTestSupport.randomIp;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

import app.dual.dual_license_server.auth.OtpCode;
import app.dual.dual_license_server.business.BusinessInvite;
import app.dual.dual_license_server.common.Hashes;
import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.device.Device;
import app.dual.dual_license_server.user.Identity;
import app.dual.dual_license_server.user.User;

/** The store review account: its fixed code works for app sign-in, sign-up and deletion, and nowhere else. */
@TestPropertySource(properties = { "app.review-account.email=Store-Review@theja.in, store-review-pro@theja.in", "app.review-account.code=482915" })
@ExtendWith(OutputCaptureExtension.class)
class ReviewAccountTests extends AdminTestBase {

	private static final String EMAIL = "store-review@theja.in";

	private static final String SECOND_EMAIL = "store-review-pro@theja.in";

	private static final String CODE = "482915";

	@BeforeEach
	void forgetTheAccount() {
		this.mongo.remove(Query.query(Criteria.where("email").in(EMAIL, SECOND_EMAIL)), User.class).block();
		this.mongo.remove(Query.query(Criteria.where("subject").in(EMAIL, "g-" + EMAIL, SECOND_EMAIL)), Identity.class).block();
		this.mongo.remove(Query.query(Criteria.where("email").is(EMAIL)), Staff.class).block();
		this.mongo.remove(Query.query(Criteria.where("emailHash").is(Hashes.sha256(EMAIL))), BusinessInvite.class).block();
		this.mongo.remove(new Query(), OtpCode.class).block();
	}

	WebTestClient.ResponseSpec start(String email, String intent, String client, String ip) {
		return this.client.post().uri("/v1/auth/email/start").header("X-Forwarded-For", ip)
			.bodyValue(Map.of("email", email, "intent", intent, "client", client)).exchange();
	}

	WebTestClient.ResponseSpec verify(String email, String code, String install, String client, String ip) {
		return this.client.post().uri("/v1/auth/email/verify").header("X-Forwarded-For", ip)
			.bodyValue(Map.of("email", email, "code", code, "device", device(install), "client", client, "displayName", "Reviewer"))
			.exchange();
	}

	WebTestClient.ResponseSpec signIn(String install, String ip) {
		return verify(EMAIL, CODE, install, "APP", ip);
	}

	/** Signs up with the fixed code. */
	AppUser signUp() {
		start(EMAIL, "SIGN_UP", "APP", randomIp()).expectStatus().isAccepted().expectBody().isEmpty();
		String body = signIn("install-1", randomIp()).expectStatus().isOk().expectBody(String.class).returnResult().getResponseBody();
		return new AppUser(JsonPath.read(body, "$.user.id"), JsonPath.read(body, "$.device.id"), JsonPath.read(body, "$.accessToken"),
				EMAIL);
	}

	void assertInvalidCode(WebTestClient.ResponseSpec response) {
		response.expectStatus().isUnauthorized().expectBody().jsonPath("$.type").isEqualTo("/problems/invalid-code");
	}

	@Test
	void eachEmailOfTheListUsesTheSameCode() {
		int sent = sender().sentCount(SECOND_EMAIL);
		start(SECOND_EMAIL, "SIGN_UP", "APP", randomIp()).expectStatus().isAccepted();
		verify(SECOND_EMAIL, CODE, "install-2", "APP", randomIp()).expectStatus().isOk().expectBody()
			.jsonPath("$.user.email").isEqualTo(SECOND_EMAIL);
		signUp();
		assertThat(sender().sentCount(SECOND_EMAIL)).isEqualTo(sent);
		String other = randomEmail();
		start(other, "SIGN_UP", "APP", randomIp()).expectStatus().isAccepted();
		assertInvalidCode(verify(other, CODE, "install-3", "APP", randomIp()));
	}

	@Test
	void signsUpAndInAgainAndAgainWithoutAnyEmail(CapturedOutput output) {
		int sent = sender().sentCount(EMAIL);
		// The same answers as any other address.
		start(EMAIL, "SIGN_IN", "APP", randomIp()).expectStatus().isNotFound();
		// Without a sign-up started, the code never creates a user.
		signIn("install-1", randomIp()).expectStatus().isNotFound();
		AppUser user = signUp();
		start(EMAIL, "SIGN_UP", "APP", randomIp()).expectStatus().isEqualTo(409);

		start(EMAIL.toUpperCase(), "SIGN_IN", "APP", randomIp()).expectStatus().isAccepted();
		String ip = randomIp();
		for (int i = 0; i < 7; i++) {
			// Right codes don't use up the wrong-code limit, and the code outlives any emailed one.
			verify(EMAIL.toUpperCase(), CODE, "install-1", "APP", ip).expectStatus().isOk().expectBody()
				.jsonPath("$.user.id").isEqualTo(user.userId());
		}
		assertThat(sender().sentCount(EMAIL)).isEqualTo(sent);
		assertThat(output).doesNotContain(CODE);
	}

	@Test
	void deletesTheAccountInTheAppAndSignsUpAgain() {
		AppUser user = signUp();
		int sent = sender().sentCount(EMAIL);
		this.client.post().uri("/v1/me/deletion/start").header("X-Forwarded-For", randomIp())
			.headers(h -> h.setBearerAuth(user.access())).exchange().expectStatus().isAccepted()
			.expectBody().jsonPath("$.appleAuthorizationNeeded").isEqualTo(false);
		assertInvalidCode(confirmDeletion(user, "111111"));
		confirmDeletion(user, CODE).expectStatus().isNoContent();
		assertThat(sender().sentCount(EMAIL)).isEqualTo(sent);
		assertThat(signUp().userId()).isNotEqualTo(user.userId());
	}

	WebTestClient.ResponseSpec confirmDeletion(AppUser user, String code) {
		return this.client.post().uri("/v1/me/deletion/confirm").header("X-Forwarded-For", randomIp())
			.headers(h -> h.setBearerAuth(user.access())).bodyValue(Map.of("code", code)).exchange();
	}

	@Test
	void theWebsiteDeletionEmailsACodeAndRefusesTheFixedOne() {
		signUp();
		int sent = sender().sentCount(EMAIL);
		this.client.post().uri("/v1/account-deletion/start").header("X-Forwarded-For", randomIp())
			.bodyValue(Map.of("email", EMAIL)).exchange().expectStatus().isAccepted();
		assertThat(sender().sentCount(EMAIL)).isEqualTo(sent + 1);
		assertInvalidCode(this.client.post().uri("/v1/account-deletion/verify").header("X-Forwarded-For", randomIp())
			.bodyValue(Map.of("email", EMAIL, "code", CODE)).exchange());
	}

	@Test
	void theConsoleRefusesIt() {
		signUp();
		start(EMAIL, "SIGN_IN", "CONSOLE", randomIp()).expectStatus().isForbidden();
		start(EMAIL, "SIGN_IN", "APP", randomIp()).expectStatus().isAccepted();
		assertInvalidCode(verify(EMAIL, CODE, "browser-1", "CONSOLE", randomIp()));
	}

	@Test
	void staffGetNormalCodesEverywhere(CapturedOutput output) {
		this.staff.save(insertStaff(StaffRole.SUPPORT, Staff.Status.ACTIVE).withEmail(EMAIL)).block();
		String staffCode = emailCode(EMAIL);
		assertInvalidCode(emailVerify(EMAIL, CODE));
		emailVerify(EMAIL, staffCode).expectStatus().isOk();

		int sent = sender().sentCount(EMAIL);
		start(EMAIL, "SIGN_UP", "APP", randomIp()).expectStatus().isAccepted();
		assertThat(sender().sentCount(EMAIL)).isEqualTo(sent + 1);
		assertInvalidCode(signIn("install-1", randomIp()));
		verify(EMAIL, sender().lastCode(EMAIL), "install-1", "APP", randomIp()).expectStatus().isOk();
		assertThat(output).contains("app.review-account").doesNotContain(CODE);
	}

	@Test
	void anInvitedOrJoinedBusinessUserGetsNormalCodes() {
		this.client.post().uri("/dev/businesses").bodyValue(Map.of("name", "Acme " + Ids.newId(), "ownerEmail", EMAIL, "ownerName",
				"Owner Name", "ownerUsesSeat", true)).exchange().expectStatus().isCreated();
		int sent = sender().sentCount(EMAIL);
		start(EMAIL, "SIGN_UP", "APP", randomIp()).expectStatus().isAccepted();
		assertThat(sender().sentCount(EMAIL)).isEqualTo(sent + 1);
		assertInvalidCode(signIn("install-1", randomIp()));
		verify(EMAIL, sender().lastCode(EMAIL), "install-1", "APP", randomIp()).expectStatus().isOk();
		// Joined now: the app and the console both need the emailed code.
		for (String client : new String[] { "APP", "CONSOLE" }) {
			start(EMAIL, "SIGN_IN", client, randomIp()).expectStatus().isAccepted();
			assertInvalidCode(verify(EMAIL, CODE, "install-1", client, randomIp()));
			verify(EMAIL, sender().lastCode(EMAIL), "install-1", client, randomIp()).expectStatus().isOk();
		}
	}

	@Test
	void fiveWrongCodesStopThatAddressOnly() {
		signUp();
		String ip = randomIp();
		for (int i = 0; i < 5; i++) {
			assertInvalidCode(verify(EMAIL, "11111" + i, "install-1", "APP", ip));
		}
		signIn("install-1", ip).expectStatus().isEqualTo(429).expectHeader().exists(HttpHeaders.RETRY_AFTER).expectBody()
			.jsonPath("$.type").isEqualTo("/problems/rate-limited");
		signIn("install-1", randomIp()).expectStatus().isOk();

		// One IPv6 connection has a whole /64, so it counts as one address.
		String network = "2001:db8:" + Integer.toHexString((int) (System.nanoTime() & 0xffff)) + ":1::";
		for (int i = 1; i <= 5; i++) {
			assertInvalidCode(verify(EMAIL, "111111", "install-1", "APP", network + i));
		}
		signIn("install-1", network + "6").expectStatus().isEqualTo(429);
	}

	@Test
	void askingForCodesIsLimitedPerAddressNotForTheReviewer() {
		signUp();
		String ip = randomIp();
		for (int i = 0; i < 5; i++) {
			start(EMAIL, "SIGN_IN", "APP", ip).expectStatus().isAccepted();
		}
		start(EMAIL, "SIGN_IN", "APP", ip).expectStatus().isEqualTo(429);
		start(EMAIL, "SIGN_IN", "APP", randomIp()).expectStatus().isAccepted();
	}

	@Test
	void aNewDeviceSignsOutTheLongestUnusedOneInsteadOfStoppingAtTheLimit() {
		AppUser user = signUp();
		signIn("install-2", randomIp()).expectStatus().isOk();
		Device first = this.mongo.findById(user.deviceId(), Device.class).block();
		assertThat(first.revokedReason()).isEqualTo(Device.RevokedReason.SIGNED_OUT);
		assertThat(this.mongo.count(Query.query(Criteria.where("userId").is(user.userId()).and("revokedAt").isNull()), Device.class)
			.block()).isEqualTo(1);

		// Everyone else still stops at the limit.
		AppUser other = appUser(randomEmail());
		appSignIn(other.email()).expectStatus().isEqualTo(409).expectBody().jsonPath("$.type").isEqualTo("/problems/device-limit");
	}

}
