package app.dual.dual_license_server.admin;

import static app.dual.dual_license_server.auth.AuthTestSupport.adminGoogleToken;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import app.dual.dual_license_server.common.Hashes;

/** Staff sign-in: Google domain checks, enrolment, TOTP, pending sign-ins and the bootstrap Owner. */
class AdminSignInTests extends AdminTestBase {

	@Test
	void googleMustBeTheAllowedDomainWithHdAndAVerifiedEmail() {
		Staff member = insertStaff(StaffRole.SUPPORT, Staff.Status.ACTIVE);
		String other = "someone@gmail.com";
		googleStep(adminGoogleToken(member.email(), null, true)).expectStatus().isForbidden().expectBody()
			.jsonPath("$.type").isEqualTo("/problems/admin-domain-not-allowed");
		googleStep(adminGoogleToken(member.email(), "other.in", true)).expectStatus().isForbidden().expectBody()
			.jsonPath("$.type").isEqualTo("/problems/admin-domain-not-allowed");
		googleStep(adminGoogleToken(other, "theja.in", true)).expectStatus().isForbidden().expectBody()
			.jsonPath("$.type").isEqualTo("/problems/admin-domain-not-allowed");
		googleStep(adminGoogleToken(member.email(), "theja.in", false)).expectStatus().isForbidden().expectBody()
			.jsonPath("$.type").isEqualTo("/problems/admin-domain-not-allowed");
		googleStep(adminGoogleToken(member.email(), "theja.in", true)).expectStatus().isOk().expectBody()
			.jsonPath("$.next").isEqualTo("TOTP")
			.jsonPath("$.secret").doesNotExist();
	}

	@Test
	void unknownAndDisabledStaffGetTheSameAnswer() {
		Staff disabled = insertStaff(StaffRole.SUPPORT, Staff.Status.DISABLED);
		String unknown = new String(googleStep(adminGoogleToken(staffEmail(), "theja.in", true)).expectStatus().isForbidden()
			.expectBody().returnResult().getResponseBody());
		String off = new String(googleStep(adminGoogleToken(disabled.email(), "theja.in", true)).expectStatus().isForbidden()
			.expectBody().returnResult().getResponseBody());
		assertThat(off).isEqualTo(unknown).contains("/problems/admin-not-staff");
	}

	@Test
	void invitedStaffEnrolThenTheFirstGoodCodeActivatesThem() {
		Staff invited = this.staff.insert(Staff.builder().id(app.dual.dual_license_server.common.Ids.newId()).email(staffEmail())
			.name("New Staff").role(StaffRole.VIEWER).status(Staff.Status.INVITED).createdAt(Instant.now()).build()).block();
		String body = googleStep(adminGoogleToken(invited.email(), "theja.in", true)).expectStatus().isOk().expectBody(String.class)
			.returnResult().getResponseBody();
		assertThat((String) JsonPath.read(body, "$.next")).isEqualTo("ENROLL");
		String secret = JsonPath.read(body, "$.secret");
		assertThat((String) JsonPath.read(body, "$.otpauthUri")).startsWith("otpauth://totp/").contains("secret=" + secret);
		totpStep(JsonPath.read(body, "$.pendingToken"), nextCode(secret)).expectStatus().isOk().expectBody()
			.jsonPath("$.accessToken").isNotEmpty()
			.jsonPath("$.refreshToken").isNotEmpty()
			.jsonPath("$.staff.id").isEqualTo(invited.id())
			.jsonPath("$.staff.role").isEqualTo("VIEWER");
		assertThat(this.staff.findById(invited.id()).block().status()).isEqualTo(Staff.Status.ACTIVE);
		assertThat(this.staff.findById(invited.id()).block().totpSecretEnc()).doesNotContain(secret);
		googleStep(adminGoogleToken(invited.email(), "theja.in", true)).expectStatus().isOk().expectBody()
			.jsonPath("$.next").isEqualTo("TOTP");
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
		googleStep(adminGoogleToken("boss@theja.in", "theja.in", true)).expectStatus().isOk().expectBody()
			.jsonPath("$.next").isEqualTo("ENROLL");
		Staff boss = this.staff.findByEmail("boss@theja.in").block();
		assertThat(boss.role()).isEqualTo(StaffRole.OWNER);
		assertThat(boss.status()).isEqualTo(Staff.Status.INVITED);
		// Another Owner exists: the bootstrap email is just an unknown email again.
		this.staff.delete(boss).block();
		insertStaff(StaffRole.OWNER, Staff.Status.ACTIVE);
		googleStep(adminGoogleToken("boss@theja.in", "theja.in", true)).expectStatus().isForbidden().expectBody()
			.jsonPath("$.type").isEqualTo("/problems/admin-not-staff");
		assertThat(this.staff.findByEmail("boss@theja.in").blockOptional()).isEmpty();
	}

}
