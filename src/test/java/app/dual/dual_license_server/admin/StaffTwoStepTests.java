package app.dual.dual_license_server.admin;

import static app.dual.dual_license_server.auth.AuthTestSupport.randomIp;
import static app.dual.dual_license_server.billing.BillingTestSupport.eventually;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.test.web.reactive.server.EntityExchangeResult;
import org.springframework.test.web.reactive.server.WebTestClient;

import app.dual.dual_license_server.business.AuditEvent;
import app.dual.dual_license_server.common.Ids;

/** The optional staff authenticator: skip, enrol, replace, remove, reset, and step-up by emailed code. */
class StaffTwoStepTests extends AdminTestBase {

	Staff invited(StaffRole role) {
		return this.staff.insert(Staff.builder().id(Ids.newId()).email(staffEmail()).name("New Staff").role(role)
			.status(Staff.Status.INVITED).createdAt(Instant.now()).build()).block();
	}

	WebTestClient.ResponseSpec skip(String pendingToken) {
		return this.client.post().uri("/admin/v1/auth/skip-totp").header("X-Forwarded-For", randomIp())
			.bodyValue(Map.of("pendingToken", pendingToken)).exchange();
	}

	/** Signed in without an authenticator. */
	Signed skipped(StaffRole role) {
		return skippedAgain(invited(role));
	}

	Signed skippedAgain(Staff member) {
		EntityExchangeResult<String> result = skip(pendingToken(member.email())).expectStatus().isOk().expectBody(String.class)
			.returnResult();
		return new Signed(member.id(), member.email(), null, JsonPath.read(result.getResponseBody(), "$.accessToken"),
				refreshCookie(result).getValue());
	}

	String emailedCode(Signed s) {
		post("/admin/v1/auth/step-up/email", s, Map.of()).expectStatus().isAccepted();
		return sender().stepUpCode(s.email());
	}

	/** A step-up action whose only effect is an audit: revealing nothing, refused only by the step-up. */
	WebTestClient.ResponseSpec resetOther(Signed s, String code) {
		return post("/admin/v1/staff/" + insertStaff(StaffRole.VIEWER, Staff.Status.ACTIVE).id() + "/totp/reset", s, stepUp(code));
	}

	Staff stored(Signed s) {
		return this.staff.findById(s.staffId()).block();
	}

	long audits(String action, String targetId) {
		return this.mongo.count(Query.query(Criteria.where("action").is(action).and("targetId").is(targetId)), AuditEvent.class).block();
	}

	static void problem(WebTestClient.ResponseSpec response, int status, String type) {
		response.expectStatus().isEqualTo(status).expectBody().jsonPath("$.type").isEqualTo("/problems/" + type);
	}

	@Test
	void skippingActivatesAndTheChoiceComesBack() {
		Staff member = invited(StaffRole.VIEWER);
		String body = emailStep(member.email());
		assertThat((String) JsonPath.read(body, "$.next")).isEqualTo("CHOOSE");
		assertThat((String) JsonPath.read(body, "$.secret")).isNotEmpty();
		// Nothing is kept on the member until a code from the secret is accepted.
		assertThat(this.staff.findById(member.id()).block().totpSecretEnc()).isNull();
		String pending = JsonPath.read(body, "$.pendingToken");
		skip(pending).expectStatus().isOk().expectBody().jsonPath("$.accessToken").isNotEmpty().jsonPath("$.staff.id").isEqualTo(member.id());
		problem(skip(pending), 401, "invalid-pending-sign-in");
		Staff after = this.staff.findById(member.id()).block();
		assertThat(after.status()).isEqualTo(Staff.Status.ACTIVE);
		assertThat(after.totpSecretEnc()).isNull();

		Signed again = skippedAgain(member);
		refresh(again.refresh()).expectStatus().isOk();
		Signed owner = signedIn(StaffRole.OWNER);
		get("/admin/v1/staff", owner).expectStatus().isOk().expectBody()
			.jsonPath("$[?(@.id == '" + member.id() + "')].totpEnabled").isEqualTo(false)
			.jsonPath("$[?(@.id == '" + owner.staffId() + "')].totpEnabled").isEqualTo(true);
	}

	@Test
	void anExistingAuthenticatorCantBeSkipped() {
		Staff member = insertStaff(StaffRole.SUPPORT, Staff.Status.ACTIVE);
		problem(skip(pendingToken(member.email())), 401, "invalid-pending-sign-in");

		// Two sign-ins at once: enrolling in one makes the other's token useless for skipping or enrolling.
		Staff both = invited(StaffRole.SUPPORT);
		String first = emailStep(both.email());
		String second = emailStep(both.email());
		String third = emailStep(both.email());
		totpStep(JsonPath.read(first, "$.pendingToken"), nextCode(JsonPath.read(first, "$.secret"))).expectStatus().isOk();
		problem(skip(JsonPath.read(second, "$.pendingToken")), 401, "invalid-pending-sign-in");
		problem(totpStep(JsonPath.read(third, "$.pendingToken"), nextCode(JsonPath.read(third, "$.secret"))), 401, "invalid-pending-sign-in");
		assertThat(secretOf(both)).isEqualTo(JsonPath.read(first, "$.secret"));
		assertThat(this.staff.findById(both.id()).block().totpEnrolledAt()).isNotNull();
	}

	@Test
	void anEmailedCodeStepsUpOnceForStaffWithoutAnAuthenticator() {
		Signed owner = skipped(StaffRole.OWNER);
		problem(resetOther(owner, ""), 401, "step-up-required");
		String code = emailedCode(owner);
		problem(resetOther(owner, code.equals("000000") ? "111111" : "000000"), 401, "step-up-required");
		resetOther(owner, code).expectStatus().isNoContent();
		problem(resetOther(owner, code), 401, "step-up-required");
		// It never signs anyone in.
		emailVerify(owner.email(), emailedCode(owner)).expectStatus().isUnauthorized();
	}

	@Test
	void anEmailedCodeIsRefusedWhileThereIsAnAuthenticator() {
		Signed owner = signedIn(StaffRole.OWNER);
		problem(resetOther(owner, emailedCode(owner)), 401, "step-up-required");
		resetOther(owner, nextCode(owner.secret())).expectStatus().isNoContent();
	}

	@Test
	void stepUpEmailsNeedASessionAreLimitedAndReportAFailedSend() {
		this.client.post().uri("/admin/v1/auth/step-up/email").exchange().expectStatus().isUnauthorized();
		Signed viewer = skipped(StaffRole.VIEWER);
		for (int i = 0; i < 5; i++) {
			emailedCode(viewer);
		}
		problem(post("/admin/v1/auth/step-up/email", viewer, Map.of()), 429, "rate-limited");
		Signed other = skipped(StaffRole.VIEWER);
		sender().failFor(other.email());
		problem(post("/admin/v1/auth/step-up/email", other, Map.of()), 503, "email-unavailable");
	}

	@Test
	void fiveWrongEmailedCodesEndTheCode() {
		Signed owner = skipped(StaffRole.OWNER);
		String code = emailedCode(owner);
		String wrong = code.equals("000000") ? "111111" : "000000";
		for (int i = 0; i < 4; i++) {
			problem(resetOther(owner, wrong), 401, "step-up-required");
		}
		resetOther(owner, wrong).expectStatus().value(status -> assertThat(status).isIn(401, 429));
		resetOther(owner, code).expectStatus().value(status -> assertThat(status).isIn(401, 429));
	}

	@Test
	void anAuthenticatorIsAddedReplacedAndRemoved() {
		Signed s = skipped(StaffRole.SUPPORT);
		get("/admin/v1/me/security", s).expectStatus().isOk().expectBody().jsonPath("$.totpEnabled").isEqualTo(false)
			.jsonPath("$.sessions.length()").isEqualTo(1).jsonPath("$.sessions[0].current").isEqualTo(true)
			.jsonPath("$.sessions[0].startedAt").isNotEmpty().jsonPath("$.sessions[0].lastRefreshAt").isNotEmpty();
		problem(post("/admin/v1/me/totp/start", s, Map.of()), 401, "step-up-required");
		problem(post("/admin/v1/me/totp/confirm", s, Map.of("code", "123456")), 401, "invalid-pending-sign-in");

		String first = start(s, emailedCode(s));
		problem(post("/admin/v1/me/totp/confirm", s, Map.of("code", "000000")), 401, "invalid-totp");
		assertThat(stored(s).totpSecretEnc()).isNull();
		post("/admin/v1/me/totp/confirm", s, Map.of("code", nextCode(first))).expectStatus().isNoContent();
		get("/admin/v1/me/security", s).expectBody().jsonPath("$.totpEnabled").isEqualTo(true).jsonPath("$.enrolledAt").isNotEmpty();
		assertThat(audits("staff.totp-enrol", s.staffId())).isEqualTo(1);

		// Replacing works with the current authenticator; the old one works until the new one is confirmed.
		String second = start(s, nextCode(first));
		assertThat(this.cipher.decrypt(stored(s).totpSecretEnc())).isEqualTo(first);
		post("/admin/v1/me/totp/confirm", s, Map.of("code", nextCode(second))).expectStatus().isNoContent();
		assertThat(this.cipher.decrypt(stored(s).totpSecretEnc())).isEqualTo(second);
		assertThat(audits("staff.totp-replace", s.staffId())).isEqualTo(1);

		// Lost phone: the emailed code works for removing.
		problem(delete("/admin/v1/me/totp", s, Map.of("totpCode", nextCode(first))), 401, "step-up-required");
		delete("/admin/v1/me/totp", s, Map.of("totpCode", emailedCode(s))).expectStatus().isNoContent();
		assertThat(stored(s).totpSecretEnc()).isNull();
		assertThat(stored(s).totpEnrolledAt()).isNull();
		assertThat(audits("staff.totp-remove", s.staffId())).isEqualTo(1);
		assertThat((String) JsonPath.read(emailStep(s.email()), "$.next")).isEqualTo("CHOOSE");
	}

	String start(Signed s, String code) {
		String body = post("/admin/v1/me/totp/start", s, Map.of("totpCode", code)).expectStatus().isOk().expectBody(String.class)
			.returnResult().getResponseBody();
		assertThat((String) JsonPath.read(body, "$.otpauthUri")).startsWith("otpauth://totp/");
		return JsonPath.read(body, "$.secret");
	}

	@Test
	void anOwnerResetsALostAuthenticator() {
		Signed owner = signedIn(StaffRole.OWNER);
		Signed member = signedIn(StaffRole.SUPPORT);
		String halfway = pendingToken(member.email());
		String uri = "/admin/v1/staff/" + member.staffId() + "/totp/reset";
		problem(post(uri, member, stepUp(nextCode(member.secret()))), 403, "admin-role-required");
		problem(post(uri, owner, reason()), 401, "step-up-required");
		problem(post("/admin/v1/staff/" + owner.staffId() + "/totp/reset", owner, stepUp(nextCode(owner.secret()))), 409,
				"self-change-not-allowed");
		problem(post("/admin/v1/staff/nope/totp/reset", owner, stepUp(nextCode(owner.secret()))), 404, "staff-not-found");
		post(uri, owner, stepUp(nextCode(owner.secret()))).expectStatus().isNoContent();

		get("/admin/v1/me/security", member).expectStatus().isUnauthorized();
		refresh(member.refresh()).expectStatus().isUnauthorized();
		problem(totpStep(halfway, nextCode(member.secret())), 401, "invalid-pending-sign-in");
		assertThat(audits("staff.totp-reset", member.staffId())).isEqualTo(1);
		eventually(() -> sender().billingEmails().contains(member.email() + " staff-totp-reset"));
		Staff after = stored(member);
		assertThat(after.status()).isEqualTo(Staff.Status.ACTIVE);
		skippedAgain(after);
	}

	@Test
	void enablingAMemberWhoSkippedKeepsThemActive() {
		Signed owner = signedIn(StaffRole.OWNER);
		Signed member = skipped(StaffRole.VIEWER);
		for (String status : List.of("DISABLED", "ACTIVE")) {
			patch("/admin/v1/staff/" + member.staffId(), owner, Map.of("status", status, "reason", "Holiday cover", "totpCode",
					nextCode(owner.secret()))).expectStatus().isOk().expectBody().jsonPath("$.status").isEqualTo(status);
		}
	}

}
