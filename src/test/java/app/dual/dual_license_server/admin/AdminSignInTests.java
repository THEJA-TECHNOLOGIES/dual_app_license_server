package app.dual.dual_license_server.admin;

import static app.dual.dual_license_server.auth.AuthTestSupport.device;
import static app.dual.dual_license_server.auth.AuthTestSupport.randomIp;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Map;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import app.dual.dual_license_server.common.Hashes;
import app.dual.dual_license_server.common.Ids;

/** Staff sign-in: email codes, enrolment, TOTP, pending sign-ins and the bootstrap Owner. */
class AdminSignInTests extends AdminTestBase {

	@Test
	void emailStartAnswersTheSameForStaffAndEveryoneElse() {
		Staff active = insertStaff(StaffRole.SUPPORT, Staff.Status.ACTIVE);
		Staff disabled = insertStaff(StaffRole.SUPPORT, Staff.Status.DISABLED);
		// Staff in the list but not in the allowed domain.
		Staff outside = this.staff.insert(Staff.builder().id(Ids.newId()).email("viewer-" + Ids.newId() + "@gmail.com")
			.name("Outside").role(StaffRole.VIEWER).status(Staff.Status.ACTIVE).createdAt(Instant.now()).build()).block();
		emailStart(active.email()).expectStatus().isAccepted().expectBody().isEmpty();
		assertThat(sender().lastCode(active.email())).isNotNull();
		for (String other : new String[] { staffEmail(), "someone@gmail.com", disabled.email(), outside.email() }) {
			emailStart(other).expectStatus().isAccepted().expectBody().isEmpty();
			assertThat(sender().lastCode(other)).as(other).isNull();
		}
	}

	@Test
	void verifyThenTotpAndWrongCodes() {
		Staff member = insertStaff(StaffRole.SUPPORT, Staff.Status.ACTIVE);
		String code = emailCode(member.email());
		String wrong = code.equals("000000") ? "111111" : "000000";
		emailVerify(member.email(), wrong).expectStatus().isUnauthorized().expectBody()
			.jsonPath("$.type").isEqualTo("/problems/invalid-code");
		String body = emailVerify(member.email(), code).expectStatus().isOk().expectBody(String.class).returnResult().getResponseBody();
		assertThat((String) JsonPath.read(body, "$.next")).isEqualTo("TOTP");
		totpStep(JsonPath.read(body, "$.pendingToken"), nextCode(secretOf(member))).expectStatus().isOk().expectBody()
			.jsonPath("$.staff.id").isEqualTo(member.id());
		// Used once.
		emailVerify(member.email(), code).expectStatus().isUnauthorized();
	}

	@Test
	void staffCodesAndUserCodesNeverCross() {
		Staff member = insertStaff(StaffRole.SUPPORT, Staff.Status.ACTIVE);
		String staffCode = emailCode(member.email());
		this.client.post().uri("/v1/auth/email/verify").header("X-Forwarded-For", randomIp())
			.bodyValue(Map.of("email", member.email(), "code", staffCode, "device", device("install-x"), "displayName", "X"))
			.exchange().expectStatus().isUnauthorized().expectBody().jsonPath("$.type").isEqualTo("/problems/invalid-code");

		// A user who happens to share the address gets a user code; it doesn't work for staff.
		this.client.post().uri("/v1/auth/email/start").header("X-Forwarded-For", randomIp())
			.bodyValue(Map.of("email", member.email(), "intent", "SIGN_UP")).exchange().expectStatus().isAccepted();
		String userCode = sender().lastCode(member.email());
		emailVerify(member.email(), userCode).expectStatus().isUnauthorized();
		// The staff code is still there and still works.
		emailVerify(member.email(), staffCode).expectStatus().isOk();
	}

	@Test
	void codeRequestsAreRateLimitedPerEmail() {
		Staff member = insertStaff(StaffRole.SUPPORT, Staff.Status.ACTIVE);
		for (int i = 0; i < 5; i++) {
			emailStart(member.email()).expectStatus().isAccepted();
		}
		emailStart(member.email()).expectStatus().isEqualTo(429).expectBody().jsonPath("$.type").isEqualTo("/problems/rate-limited");
	}

	@Test
	void disabledStaffCantVerify() {
		Staff member = insertStaff(StaffRole.SUPPORT, Staff.Status.ACTIVE);
		String code = emailCode(member.email());
		this.staff.save(member.withStatus(Staff.Status.DISABLED)).block();
		emailVerify(member.email(), code).expectStatus().isForbidden().expectBody()
			.jsonPath("$.type").isEqualTo("/problems/admin-not-staff");
	}

	@Test
	void invitedStaffEnrolThenTheFirstGoodCodeActivatesThem() {
		Staff invited = this.staff.insert(Staff.builder().id(Ids.newId()).email(staffEmail())
			.name("New Staff").role(StaffRole.VIEWER).status(Staff.Status.INVITED).createdAt(Instant.now()).build()).block();
		String body = emailStep(invited.email());
		assertThat((String) JsonPath.read(body, "$.next")).isEqualTo("CHOOSE");
		String secret = JsonPath.read(body, "$.secret");
		assertThat((String) JsonPath.read(body, "$.otpauthUri")).startsWith("otpauth://totp/").contains("secret=" + secret);
		totpStep(JsonPath.read(body, "$.pendingToken"), nextCode(secret)).expectStatus().isOk().expectBody()
			.jsonPath("$.accessToken").isNotEmpty()
			.jsonPath("$.refreshToken").doesNotExist()
			.jsonPath("$.staff.id").isEqualTo(invited.id())
			.jsonPath("$.staff.role").isEqualTo("VIEWER");
		assertThat(this.staff.findById(invited.id()).block().status()).isEqualTo(Staff.Status.ACTIVE);
		assertThat(this.staff.findById(invited.id()).block().totpSecretEnc()).doesNotContain(secret);
		assertThat((String) JsonPath.read(emailStep(invited.email()), "$.next")).isEqualTo("TOTP");
	}

	@Test
	void wrongCodesAreRefusedAndTheFifthEndsThePendingSignIn() {
		Staff member = insertStaff(StaffRole.SUPPORT, Staff.Status.ACTIVE);
		String pending = pendingToken(member.email());
		for (int i = 0; i < 5; i++) {
			totpStep(pending, "000000").expectStatus().isUnauthorized().expectBody().jsonPath("$.type").isEqualTo("/problems/invalid-totp");
		}
		totpStep(pending, nextCode(secretOf(member))).expectStatus().isUnauthorized().expectBody()
			.jsonPath("$.type").isEqualTo("/problems/invalid-pending-sign-in");
	}

	@Test
	void aStepIsAcceptedOnlyOnce() {
		Staff member = insertStaff(StaffRole.SUPPORT, Staff.Status.ACTIVE);
		String code = nextCode(secretOf(member));
		totpStep(pendingToken(member.email()), code).expectStatus().isOk();
		totpStep(pendingToken(member.email()), code).expectStatus().isUnauthorized().expectBody()
			.jsonPath("$.type").isEqualTo("/problems/invalid-totp");
	}

	@Test
	void aPendingSignInIsSingleUseAndExpires() {
		Staff member = insertStaff(StaffRole.SUPPORT, Staff.Status.ACTIVE);
		String secret = secretOf(member);
		String pending = pendingToken(member.email());
		totpStep(pending, nextCode(secret)).expectStatus().isOk();
		totpStep(pending, nextCode(secret)).expectStatus().isUnauthorized().expectBody()
			.jsonPath("$.type").isEqualTo("/problems/invalid-pending-sign-in");

		String expiring = pendingToken(member.email());
		this.mongo.updateFirst(Query.query(Criteria.where("_id").is(Hashes.sha256(expiring))),
				new Update().set("expiresAt", CLOCK.instant().minusSeconds(1)), StaffPendingSignIn.class).block();
		totpStep(expiring, nextCode(secret)).expectStatus().isUnauthorized().expectBody()
			.jsonPath("$.type").isEqualTo("/problems/invalid-pending-sign-in");
	}

	@Test
	void theBootstrapOwnerIsCreatedOnlyWhileThereIsNoOwner() {
		this.mongo.remove(new Query(), Staff.class).block();
		assertThat((String) JsonPath.read(emailStep("boss@theja.in"), "$.next")).isEqualTo("CHOOSE");
		Staff boss = this.staff.findByEmail("boss@theja.in").block();
		assertThat(boss.role()).isEqualTo(StaffRole.OWNER);
		assertThat(boss.status()).isEqualTo(Staff.Status.INVITED);
		// Another Owner exists: the bootstrap email is just an unknown email again.
		this.staff.delete(boss).block();
		insertStaff(StaffRole.OWNER, Staff.Status.ACTIVE);
		assertThat(emailCode("boss@theja.in")).isNull();
		assertThat(this.staff.findByEmail("boss@theja.in").blockOptional()).isEmpty();
	}

}
