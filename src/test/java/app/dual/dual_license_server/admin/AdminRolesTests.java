package app.dual.dual_license_server.admin;

import static app.dual.dual_license_server.auth.AuthTestSupport.randomEmail;

import java.util.Map;

import org.junit.jupiter.api.Test;

/** Which staff roles may call what, and where a step-up code is needed. */
class AdminRolesTests extends AdminTestBase {

	@Test
	void readViewsAreOpenToEveryRoleButLinkedAccountsAndAudit() {
		AppUser user = appUser(randomEmail());
		for (StaffRole role : StaffRole.values()) {
			Signed s = signedIn(role);
			get("/admin/v1/search?q=" + user.email(), s).expectStatus().isOk();
			get("/admin/v1/users", s).expectStatus().isOk();
			get("/admin/v1/users/" + user.userId(), s).expectStatus().isOk();
			get("/admin/v1/users/" + user.userId() + "/devices", s).expectStatus().isOk();
			get("/admin/v1/users/" + user.userId() + "/licenses", s).expectStatus().isOk();
			get("/admin/v1/users/" + user.userId() + "/activity", s).expectStatus().isOk();
			boolean support = role == StaffRole.OWNER || role == StaffRole.SUPPORT;
			get("/admin/v1/users/" + user.userId() + "/linked-accounts", s).expectStatus().isEqualTo(support ? 200 : 403);
			get("/admin/v1/audit-events", s).expectStatus().isEqualTo((role == StaffRole.VIEWER) ? 403 : 200);
			get("/admin/v1/staff", s).expectStatus().isEqualTo((role == StaffRole.OWNER) ? 200 : 403);
		}
	}

	@Test
	void onlyOwnersAndSupportActOnUsersAndOnlyOwnersOnStaff() {
		AppUser user = appUser(randomEmail());
		for (StaffRole role : new StaffRole[] { StaffRole.FINANCE, StaffRole.VIEWER }) {
			Signed s = signedIn(role);
			post("/admin/v1/users/" + user.userId() + "/disable", s, reason()).expectStatus().isForbidden().expectBody()
				.jsonPath("$.type").isEqualTo("/problems/admin-role-required");
			post("/admin/v1/users/" + user.userId() + "/enable", s, reason()).expectStatus().isForbidden();
			post("/admin/v1/users/" + user.userId() + "/sign-out-all", s, reason()).expectStatus().isForbidden();
			delete("/admin/v1/users/" + user.userId() + "/devices/" + user.deviceId(), s, reason()).expectStatus().isForbidden();
			post("/admin/v1/linked-accounts/any/reveal", s, stepUp(nextCode(s.secret()))).expectStatus().isForbidden();
		}
		Signed support = signedIn(StaffRole.SUPPORT);
		post("/admin/v1/staff", support, Map.of("email", staffEmail(), "name", "X", "role", "VIEWER", "reason", "Joining support"))
			.expectStatus().isForbidden();
		patch("/admin/v1/staff/" + support.staffId(), support, Map.of("role", "OWNER", "reason", "Promote myself",
				"totpCode", nextCode(support.secret()))).expectStatus().isForbidden();
		post("/admin/v1/users/" + user.userId() + "/enable", support, reason()).expectStatus().isOk();
	}

	@Test
	void revealAndStaffChangesNeedAFreshCode() {
		Signed owner = signedIn(StaffRole.OWNER);
		Staff viewer = insertStaff(StaffRole.VIEWER, Staff.Status.ACTIVE);
		Map<String, Object> noCode = Map.of("reason", "Moved to finance", "role", "FINANCE");
		patch("/admin/v1/staff/" + viewer.id(), owner, noCode).expectStatus().isUnauthorized().expectBody()
			.jsonPath("$.type").isEqualTo("/problems/step-up-required");
		patch("/admin/v1/staff/" + viewer.id(), owner, Map.of("reason", "Moved to finance", "role", "FINANCE", "totpCode", "000000"))
			.expectStatus().isUnauthorized().expectBody().jsonPath("$.type").isEqualTo("/problems/step-up-required");
		delete("/admin/v1/staff/" + viewer.id(), owner, reason()).expectStatus().isUnauthorized().expectBody()
			.jsonPath("$.type").isEqualTo("/problems/step-up-required");
		patch("/admin/v1/staff/" + viewer.id(), owner, Map.of("reason", "Moved to finance", "role", "FINANCE", "totpCode",
				nextCode(owner.secret()))).expectStatus().isOk().expectBody().jsonPath("$.role").isEqualTo("FINANCE");
	}

}
