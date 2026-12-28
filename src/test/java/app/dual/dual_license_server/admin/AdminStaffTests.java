package app.dual.dual_license_server.admin;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Query;

/** Staff management: invite, last-Owner and self-change protection, disabling ends sessions. */
class AdminStaffTests extends AdminTestBase {

	@Test
	void anOwnerInvitesStaffInTheAllowedDomain() {
		Signed owner = signedIn(StaffRole.OWNER);
		String email = staffEmail();
		post("/admin/v1/staff", owner, Map.of("email", email, "name", "Ravi", "role", "SUPPORT", "reason", "Joining support"))
			.expectStatus().isCreated().expectBody()
			.jsonPath("$.status").isEqualTo("INVITED")
			.jsonPath("$.role").isEqualTo("SUPPORT")
			.jsonPath("$.invitedBy").isEqualTo(owner.staffId());
		assertThat(sender().staffInviteUrl(email)).isEqualTo("https://dualapp.theja.in/admin");
		post("/admin/v1/staff", owner, Map.of("email", email, "name", "Ravi", "role", "SUPPORT", "reason", "Joining support"))
			.expectStatus().isEqualTo(409);
		post("/admin/v1/staff", owner, Map.of("email", "ravi@gmail.com", "name", "Ravi", "role", "SUPPORT", "reason", "Joining support"))
			.expectStatus().isBadRequest().expectBody().jsonPath("$.errors[0].field").isEqualTo("email")
			.jsonPath("$.errors[0].message").isEqualTo("Use an email from theja.in");
		get("/admin/v1/staff", owner).expectStatus().isOk().expectBody().jsonPath("$[?(@.email == '" + email + "')]").exists();
	}

	@Test
	void testAccountResetIsNotFoundWhereTestAccountsAreOff() {
		Signed owner = signedIn(StaffRole.OWNER);
		post("/admin/v1/test-accounts/reset", owner, stepUp(nextCode(owner.secret()))).expectStatus().isNotFound();
	}

	@Test
	void theLastActiveOwnerStaysAndNobodyChangesThemselves() {
		this.mongo.remove(new Query(), Staff.class).block();
		Signed only = signedIn(StaffRole.OWNER);
		patch("/admin/v1/staff/" + only.staffId(), only, Map.of("role", "SUPPORT", "reason", "Stepping down", "totpCode",
				nextCode(only.secret()))).expectStatus().isEqualTo(409).expectBody().jsonPath("$.type").isEqualTo("/problems/last-owner");
		delete("/admin/v1/staff/" + only.staffId(), only, stepUp(nextCode(only.secret()))).expectStatus().isEqualTo(409).expectBody()
			.jsonPath("$.type").isEqualTo("/problems/last-owner");

		signedIn(StaffRole.OWNER);
		patch("/admin/v1/staff/" + only.staffId(), only, Map.of("role", "SUPPORT", "reason", "Stepping down", "totpCode",
				nextCode(only.secret()))).expectStatus().isEqualTo(409).expectBody()
			.jsonPath("$.type").isEqualTo("/problems/self-change-not-allowed");
	}

	@Test
	void disablingEndsTheirSessionsAndRemovalKeepsActiveStaff() {
		Signed owner = signedIn(StaffRole.OWNER);
		Signed support = signedIn(StaffRole.SUPPORT);
		get("/admin/v1/search?q=ab", support).expectStatus().isOk();
		patch("/admin/v1/staff/" + support.staffId(), owner, Map.of("status", "DISABLED", "reason", "Left the company", "totpCode",
				nextCode(owner.secret()))).expectStatus().isOk().expectBody().jsonPath("$.status").isEqualTo("DISABLED");
		get("/admin/v1/search?q=ab", support).expectStatus().isUnauthorized();
		refresh(support.refresh()).expectStatus().isUnauthorized();

		Signed viewer = signedIn(StaffRole.VIEWER);
		delete("/admin/v1/staff/" + viewer.staffId(), owner, stepUp(nextCode(owner.secret()))).expectStatus().isNoContent();
		assertThat(this.staff.findById(viewer.staffId()).block().status()).isEqualTo(Staff.Status.DISABLED);
		get("/admin/v1/search?q=ab", viewer).expectStatus().isUnauthorized();

		Staff invited = insertStaff(StaffRole.FINANCE, Staff.Status.INVITED);
		delete("/admin/v1/staff/" + invited.id(), owner, stepUp(nextCode(owner.secret()))).expectStatus().isNoContent();
		assertThat(this.staff.findById(invited.id()).blockOptional()).isEmpty();
	}

}
