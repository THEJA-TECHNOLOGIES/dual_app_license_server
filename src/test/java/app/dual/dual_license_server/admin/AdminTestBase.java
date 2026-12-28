package app.dual.dual_license_server.admin;

import static app.dual.dual_license_server.auth.AuthTestSupport.device;
import static app.dual.dual_license_server.auth.AuthTestSupport.googleToken;
import static app.dual.dual_license_server.auth.AuthTestSupport.randomIp;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;

import com.jayway.jsonpath.JsonPath;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.context.annotation.Import;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.reactive.server.EntityExchangeResult;
import org.springframework.test.web.reactive.server.WebTestClient;

import app.dual.dual_license_server.TestcontainersConfiguration;
import app.dual.dual_license_server.auth.AuthTestSupport;
import app.dual.dual_license_server.auth.IdTokenDecoders;
import app.dual.dual_license_server.business.Business;
import app.dual.dual_license_server.business.BusinessService;
import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.common.security.DataCipher;
import app.dual.dual_license_server.common.security.Totp;
import app.dual.dual_license_server.notification.CapturingEmailSender;
import app.dual.dual_license_server.notification.EmailSender;

/**
 * Shared setup for the Theja Admin tests: allowed domain {@code theja.in}, emails (and so sign-in
 * codes) captured, and a clock that moves forward 30 seconds per TOTP code so each code
 * falls in a new step.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = { "app.trust-proxy=true",
		"app.auth.google.client-ids=test-client.apps.googleusercontent.com", "app.auth.apple.audiences=app.dual.test",
		"app.dev-tools.enabled=true", "app.admin.allowed-domain=theja.in", "app.admin.bootstrap-owner-email=boss@theja.in",
		"app.mail.site-url=https://dualapp.theja.in", "app.admin.cookie-secure=true" })
@AutoConfigureWebTestClient
@Import(TestcontainersConfiguration.class)
abstract class AdminTestBase {

	static final MovableClock CLOCK = new MovableClock();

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

	@TestBean
	Clock clock;

	static Clock clock() {
		return CLOCK;
	}

	@Autowired
	WebTestClient client;

	@Autowired
	ReactiveMongoTemplate mongo;

	@Autowired
	StaffRepository staff;

	@Autowired
	DataCipher cipher;

	@Autowired
	BusinessService businessService;

	/** A signed-in staff member: their TOTP secret and admin tokens. */
	/** {@code app.admin.cookie-secure} is true by default, so the name has the {@code __Secure-} prefix. */
	static final String REFRESH_COOKIE = "__Secure-theja_admin_rt";

	/** One of the allowed CORS origins in application.yaml. */
	static final String SITE_ORIGIN = "http://localhost:3000";

	record Signed(String staffId, String email, String secret, String access, String refresh) {
	}

	/** A signed-in Dual App user. */
	record AppUser(String userId, String deviceId, String access, String email) {
	}

	CapturingEmailSender sender() {
		return (CapturingEmailSender) this.emailSender;
	}

	static String staffEmail() {
		return "staff-" + Ids.newId() + "@theja.in";
	}

	/** An ACTIVE staff member with a known TOTP secret, straight in the database. */
	Staff insertStaff(StaffRole role, Staff.Status status) {
		String secret = Totp.newSecret();
		return this.staff.insert(Staff.builder()
			.id(Ids.newId())
			.email(staffEmail())
			.name("Staff " + role)
			.role(role)
			.status(status)
			.totpSecretEnc(this.cipher.encrypt(secret))
			.createdAt(Instant.now())
			.build()).block();
	}

	String secretOf(Staff member) {
		return this.cipher.decrypt(this.staff.findById(member.id()).block().totpSecretEnc());
	}

	/** Moves the clock to the next TOTP step and returns that step's code. */
	static String nextCode(String secret) {
		CLOCK.advance(Duration.ofSeconds(Totp.PERIOD_SECONDS));
		return Totp.code(secret, Totp.step(CLOCK.instant()));
	}

	WebTestClient.ResponseSpec emailStart(String email) {
		return this.client.post().uri("/admin/v1/auth/email/start").header("X-Forwarded-For", randomIp())
			.bodyValue(Map.of("email", email)).exchange();
	}

	WebTestClient.ResponseSpec emailVerify(String email, String code) {
		return this.client.post().uri("/admin/v1/auth/email/verify").header("X-Forwarded-For", randomIp())
			.bodyValue(Map.of("email", email, "code", code)).exchange();
	}

	/** Asks for a code and returns it (null when none was sent). */
	String emailCode(String email) {
		String before = sender().lastCode(email);
		emailStart(email).expectStatus().isAccepted();
		String after = sender().lastCode(email);
		return (after == null || after.equals(before)) ? null : after;
	}

	/** The email step: code requested and verified; returns the response body. */
	String emailStep(String email) {
		return emailVerify(email, emailCode(email)).expectStatus().isOk().expectBody(String.class).returnResult().getResponseBody();
	}

	String pendingToken(String email) {
		return JsonPath.read(emailStep(email), "$.pendingToken");
	}

	WebTestClient.ResponseSpec totpStep(String pendingToken, String code) {
		return this.client.post().uri("/admin/v1/auth/totp").header("X-Forwarded-For", randomIp())
			.bodyValue(Map.of("pendingToken", pendingToken, "code", code)).exchange();
	}

	Signed signIn(Staff member) {
		String secret = secretOf(member);
		EntityExchangeResult<String> result = totpStep(pendingToken(member.email()), nextCode(secret)).expectStatus().isOk()
			.expectBody(String.class).returnResult();
		return new Signed(member.id(), member.email(), secret, JsonPath.read(result.getResponseBody(), "$.accessToken"),
				refreshCookie(result).getValue());
	}

	/** The refresh token cookie a sign-in or refresh set. */
	static ResponseCookie refreshCookie(EntityExchangeResult<?> result) {
		return result.getResponseCookies().getFirst(REFRESH_COOKIE);
	}

	Signed signedIn(StaffRole role) {
		return signIn(insertStaff(role, Staff.Status.ACTIVE));
	}

	/** Refresh as the Theja Admin page does: the cookie, an allowed Origin and {@code X-Theja-Admin: 1}. */
	WebTestClient.ResponseSpec refresh(String refreshToken) {
		return this.client.post().uri("/admin/v1/auth/refresh").header("X-Forwarded-For", randomIp())
			.header(HttpHeaders.ORIGIN, SITE_ORIGIN).header("X-Theja-Admin", "1").cookie(REFRESH_COOKIE, refreshToken).exchange();
	}

	WebTestClient.ResponseSpec logout(String refreshToken) {
		return this.client.post().uri("/admin/v1/auth/logout").header(HttpHeaders.ORIGIN, SITE_ORIGIN)
			.header("X-Theja-Admin", "1").cookie(REFRESH_COOKIE, refreshToken).exchange();
	}

	WebTestClient.ResponseSpec get(String uri, Signed s) {
		return this.client.get().uri(uri).headers(h -> h.setBearerAuth(s.access())).exchange();
	}

	WebTestClient.ResponseSpec post(String uri, Signed s, Object body) {
		return this.client.post().uri(uri).headers(h -> h.setBearerAuth(s.access())).bodyValue(body).exchange();
	}

	WebTestClient.ResponseSpec put(String uri, Signed s, Object body) {
		return this.client.put().uri(uri).headers(h -> h.setBearerAuth(s.access())).bodyValue(body).exchange();
	}

	WebTestClient.ResponseSpec patch(String uri, Signed s, Object body) {
		return this.client.patch().uri(uri).headers(h -> h.setBearerAuth(s.access())).bodyValue(body).exchange();
	}

	WebTestClient.ResponseSpec delete(String uri, Signed s, Object body) {
		return this.client.method(org.springframework.http.HttpMethod.DELETE).uri(uri).headers(h -> h.setBearerAuth(s.access()))
			.bodyValue(body).exchange();
	}

	static Map<String, Object> reason() {
		return Map.of("reason", "Support ticket 4821");
	}

	static Map<String, Object> stepUp(String code) {
		Map<String, Object> body = new HashMap<>(reason());
		body.put("totpCode", code);
		return body;
	}

	/** A Dual App user signed up with Google on one Android device. */
	AppUser appUser(String email) {
		return appUser(email, null);
	}

	AppUser appUser(String email, String inviteToken) {
		Map<String, Object> body = new HashMap<>();
		body.put("idToken", googleToken("g-" + email, email, true));
		body.put("device", device("install-" + Ids.newId()));
		body.put("intent", "SIGN_UP");
		if (inviteToken != null) {
			body.put("inviteToken", inviteToken);
		}
		String response = this.client.post().uri("/v1/auth/oauth/google").header("X-Forwarded-For", randomIp()).bodyValue(body)
			.exchange().expectStatus().isOk().expectBody(String.class).returnResult().getResponseBody();
		return new AppUser(JsonPath.read(response, "$.user.id"), JsonPath.read(response, "$.device.id"),
				JsonPath.read(response, "$.accessToken"), email);
	}

	WebTestClient.ResponseSpec appSignIn(String email) {
		return this.client.post().uri("/v1/auth/oauth/google").header("X-Forwarded-For", randomIp())
			.bodyValue(Map.of("idToken", googleToken("g-" + email, email, true), "device", device("install-again"), "intent",
					"SIGN_IN"))
			.exchange();
	}

	/** A Business onboarded with dev tools, on business-pro as if it had paid, its Owner signed up. */
	AppUser businessOwner() {
		String email = AuthTestSupport.randomEmail();
		Map<String, Object> body = new HashMap<>();
		body.put("name", "Acme " + Ids.newId().substring(0, 8));
		body.put("ownerEmail", email);
		body.put("ownerName", "Owner Name");
		body.put("ownerUsesSeat", true);
		String created = this.client.post().uri("/dev/businesses").bodyValue(body).exchange().expectStatus().isCreated()
			.expectBody(String.class).returnResult().getResponseBody();
		this.businessService.applyPlan(this.mongo.findById(JsonPath.<String>read(created, "$.businessId"), Business.class).block(),
				"business-pro", 5).block();
		return appUser(email);
	}

	/** System time plus an offset that only moves forward. */
	static final class MovableClock extends Clock {

		private volatile Duration offset = Duration.ZERO;

		void advance(Duration by) {
			this.offset = this.offset.plus(by);
		}

		@Override
		public ZoneId getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(ZoneId zone) {
			throw new UnsupportedOperationException();
		}

		@Override
		public Instant instant() {
			return Instant.now().plus(this.offset);
		}

	}

}
