package app.dual.dual_license_server.business;

import static app.dual.dual_license_server.auth.AuthTestSupport.randomEmail;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import app.dual.dual_license_server.device.DeviceRepository;
import app.dual.dual_license_server.user.User;

/** Member management, sign-in rules for members, and what Dual App sees. */
class BusinessMemberTests extends BusinessTestBase {

	@Autowired
	DeviceRepository devices;

	String businessId(Session s) {
		return this.members.findByUserId(s.userId()).block().businessId();
	}

	@Test
	void suspendedMemberIsRefusedEverywhereUntilResumed() {
		Session owner = ownerOf("business-pro", 10);
		Session member = member(owner, null);
		post("/v1/business/members/" + member.userId() + "/suspend", owner, Map.of("reason", "On leave"))
			.expectStatus().isNoContent();

		get("/v1/me", member).expectStatus().isUnauthorized();
		assertThat(this.devices.findById(member.deviceId()).block().revokedAt()).isNotNull();
		google(member.email(), "SIGN_IN", "install-a", null).expectStatus().isForbidden().expectBody()
			.jsonPath("$.type").isEqualTo("/problems/member-suspended")
			.jsonPath("$.reason").isEqualTo("On leave");
		refresh(member).expectStatus().isForbidden().expectBody().jsonPath("$.type").isEqualTo("/problems/member-suspended");
		get("/v1/business", owner).expectStatus().isOk().expectBody().jsonPath("$.seats.used").isEqualTo(2);

		post("/v1/business/members/" + member.userId() + "/resume", owner, Map.of()).expectStatus().isNoContent();
		Session back = googleSignIn(member.email(), "install-a");
		get("/v1/me", back).expectStatus().isOk();
	}

	@Test
	void suspendedBusinessRefusesAllItsMembers() {
		Session owner = ownerOf("business-pro", 10);
		Session member = member(owner, null);
		this.mongo.updateFirst(Query.query(Criteria.where("_id").is(businessId(owner))),
				new Update().set("status", Business.Status.SUSPENDED).set("suspendedReason", "Unpaid"), Business.class).block();
		for (Session s : List.of(owner, member)) {
			get("/v1/me", s).expectStatus().isForbidden().expectBody().jsonPath("$.type").isEqualTo("/problems/business-suspended");
			refresh(s).expectStatus().isForbidden().expectBody()
				.jsonPath("$.type").isEqualTo("/problems/business-suspended")
				.jsonPath("$.reason").isEqualTo("Unpaid");
			google(s.email(), "SIGN_IN", "install-b", null).expectStatus().isForbidden();
		}
	}

	@Test
	void removingAMemberSignsThemOutDisablesThemAndFreesTheSeatAndAReInviteRestoresTheSameUser() {
		Session owner = ownerOf("business-plus", 2);
		Session member = member(owner, null);
		invite(owner, List.of(randomEmail()), null).expectStatus().isEqualTo(409);

		post("/v1/business/members/" + member.userId() + "/remove", owner, Map.of("reason", "Left")).expectStatus().isNoContent();
		User removed = this.users.findById(member.userId()).block();
		assertThat(removed.status()).isEqualTo(User.Status.DISABLED);
		assertThat(removed.businessId()).isNull();
		assertThat(this.members.findByUserId(member.userId()).block()).isNull();
		assertThat(this.devices.findById(member.deviceId()).block().revokedAt()).isNotNull();
		google(member.email(), "SIGN_IN", "install-a", null).expectStatus().isForbidden()
			.expectBody().jsonPath("$.type").isEqualTo("/problems/account-disabled");
		get("/v1/business", owner).expectBody().jsonPath("$.seats.used").isEqualTo(1);

		invite(owner, List.of(member.email()), null).expectStatus().isOk().expectBody()
			.jsonPath("$.results[0].outcome").isEqualTo("INVITED");
		Session back = session(google(member.email(), "SIGN_UP", "install-a", null).expectStatus().isOk()
			.expectBody(String.class).returnResult().getResponseBody(), member.email());
		assertThat(back.userId()).isEqualTo(member.userId());
		assertThat(this.users.findById(member.userId()).block().status()).isEqualTo(User.Status.ACTIVE);
		assertThat(this.members.findByUserId(member.userId()).block().businessId()).isEqualTo(businessId(owner));
	}

	@Test
	void transferOwnershipSwapsRolesOnlyToAnActiveAdminOrBilling() {
		Session owner = ownerOf("business-pro", 10);
		Session admin = member(owner, "ADMIN");
		Session plain = member(owner, null);
		post("/v1/business/transfer-owner", admin, Map.of("userId", owner.userId())).expectStatus().isForbidden();
		post("/v1/business/transfer-owner", owner, Map.of("userId", plain.userId())).expectStatus().isEqualTo(409)
			.expectBody().jsonPath("$.type").isEqualTo("/problems/invalid-transfer-target");
		post("/v1/business/transfer-owner", owner, Map.of("userId", UUID.randomUUID().toString())).expectStatus().isNotFound();

		post("/v1/business/transfer-owner", owner, Map.of("userId", admin.userId())).expectStatus().isNoContent();
		assertThat(this.members.findByUserId(admin.userId()).block().businessRole()).isEqualTo(BusinessRole.OWNER);
		assertThat(this.members.findByUserId(owner.userId()).block().businessRole()).isEqualTo(BusinessRole.ADMIN);
		assertThat(this.businesses.findById(businessId(owner)).block().ownerUserId()).isEqualTo(admin.userId());
	}

	@Test
	void roleRulesAreCheckedOnEveryEndpoint() {
		Session owner = ownerOf("business-pro", 10);
		Session admin = member(owner, "ADMIN");
		Session otherAdmin = member(owner, "ADMIN");
		Session billing = billing(owner);
		Session plain = member(owner, null);
		String base = "/v1/business/members/";

		patch(base + plain.userId(), admin, roleBody("BILLING")).expectStatus().isForbidden()
			.expectBody().jsonPath("$.type").isEqualTo("/problems/business-role-required");
		patch(base + billing.userId(), admin, roleBody(null)).expectStatus().isForbidden();
		patch(base + otherAdmin.userId(), admin, roleBody(null)).expectStatus().isForbidden();
		patch(base + owner.userId(), admin, roleBody(null)).expectStatus().isEqualTo(409)
			.expectBody().jsonPath("$.type").isEqualTo("/problems/owner-change-not-allowed");
		patch(base + plain.userId(), owner, roleBody("OWNER")).expectStatus().isBadRequest();
		patch(base + plain.userId(), owner, roleBody("ADMIN")).expectStatus().isNoContent();
		assertThat(this.members.findByUserId(plain.userId()).block().businessRole()).isEqualTo(BusinessRole.ADMIN);

		post(base + otherAdmin.userId() + "/suspend", admin, Map.of("reason", "x")).expectStatus().isForbidden();
		post(base + owner.userId() + "/suspend", admin, Map.of("reason", "x")).expectStatus().isEqualTo(409);
		post(base + owner.userId() + "/suspend", owner, Map.of("reason", "x")).expectStatus().isEqualTo(409);
		this.client.post().uri(base + owner.userId() + "/remove").headers(h -> h.setBearerAuth(owner.access())).exchange()
			.expectStatus().isEqualTo(409);
		post(base + billing.userId() + "/suspend", billing, Map.of("reason", "x")).expectStatus().isForbidden();
		post(base + admin.userId() + "/remove", billing, Map.of()).expectStatus().isForbidden();
		patch("/v1/business", admin, Map.of("name", "New name")).expectStatus().isForbidden();
		patch("/v1/business", owner, Map.of("name", "  New name ")).expectStatus().isOk().expectBody()
			.jsonPath("$.name").isEqualTo("New name");
		get("/v1/business/members", plain).expectStatus().isOk();
		get("/v1/business/members", member(owner, null)).expectStatus().isForbidden();

		Session stranger = googleSignUp(randomEmail());
		get("/v1/business", stranger).expectStatus().isForbidden();
	}

	@Test
	void anotherBusinessesMemberIs404() {
		Session owner = ownerOf("business-pro", 10);
		Session otherOwner = ownerOf("business-pro", 10);
		Session theirs = member(otherOwner, null);
		String path = "/v1/business/members/" + theirs.userId();
		patch(path, owner, roleBody(null)).expectStatus().isNotFound()
			.expectBody().jsonPath("$.type").isEqualTo("/problems/member-not-found");
		post(path + "/suspend", owner, Map.of("reason", "x")).expectStatus().isNotFound();
		post(path + "/resume", owner, Map.of()).expectStatus().isNotFound();
		post(path + "/remove", owner, Map.of()).expectStatus().isNotFound();
	}

	@Test
	void membersListHidesEmailsAndInvitesFromBilling() {
		Session owner = ownerOf("business-pro", 10);
		Session billing = billing(owner);
		invite(owner, List.of(randomEmail()), null).expectStatus().isOk();

		String full = get("/v1/business/members", owner).expectStatus().isOk().expectBody(String.class).returnResult().getResponseBody();
		assertThat((List<String>) JsonPath.read(full, "$.members[*].email")).contains(owner.email(), billing.email());
		assertThat((List<Integer>) JsonPath.read(full, "$.members[?(@.userId=='" + owner.userId() + "')].deviceCount")).containsExactly(1);
		assertThat((List<?>) JsonPath.read(full, "$.invites")).hasSize(1);

		String limited = get("/v1/business/members", billing).expectStatus().isOk().expectBody(String.class).returnResult().getResponseBody();
		assertThat((List<Object>) JsonPath.read(limited, "$.members[*].email")).containsOnlyNulls();
		assertThat((List<String>) JsonPath.read(limited, "$.members[*].name")).doesNotContainNull();
		assertThat((List<String>) JsonPath.read(limited, "$.members[*].businessRole")).contains("OWNER", "BILLING");
		assertThat((List<?>) JsonPath.read(limited, "$.invites")).isEmpty();
	}

	@Test
	void businessProfileShowsSeatsLimitsAndRole() {
		Onboarded b = onboard("business-free", 0, true);
		Session owner = googleSignUp(b.ownerEmail());
		invite(owner, List.of(randomEmail()), null).expectStatus().isOk();
		get("/v1/business", owner).expectStatus().isOk().expectBody()
			.jsonPath("$.id").isEqualTo(b.businessId())
			.jsonPath("$.planCode").isEqualTo("business-free")
			.jsonPath("$.limits.devices").isEqualTo(1)
			.jsonPath("$.limits.workspaces").isEqualTo(2)
			.jsonPath("$.limits.linkedAccountsPerWorkspace").isEqualTo(5)
			.jsonPath("$.limits.loginSync").isEqualTo(false)
			.jsonPath("$.seats.total").isEqualTo(2)
			.jsonPath("$.seats.used").isEqualTo(1)
			.jsonPath("$.seats.invited").isEqualTo(1)
			.jsonPath("$.seats.free").isEqualTo(0)
			.jsonPath("$.contactPhone").isEqualTo("+919876543210")
			.jsonPath("$.myRole").isEqualTo("OWNER");
		this.mongo.updateFirst(Query.query(Criteria.where("_id").is(b.businessId())),
				Update.update("limitOverrides", new Business.LimitOverrides(7, null)), Business.class).block();
		get("/v1/business", owner).expectBody().jsonPath("$.limits.workspaces").isEqualTo(7)
			.jsonPath("$.limits.linkedAccountsPerWorkspace").isEqualTo(5);
	}

	@Test
	void whatDualAppSees() throws Exception {
		Session owner = ownerOf("business-plus", 10);
		Session admin = member(owner, "ADMIN");
		get("/v1/me", admin).expectStatus().isOk().expectBody()
			.jsonPath("$.edition").isEqualTo("BUSINESS")
			.jsonPath("$.planCode").isEqualTo("business-plus")
			.jsonPath("$.business.id").isEqualTo(businessId(owner))
			.jsonPath("$.business.role").isEqualTo("ADMIN")
			.jsonPath("$.business.status").isEqualTo("ACTIVE");
		assertThat(admin.claims().getStringClaim("brole")).isEqualTo("ADMIN");
		Session plain = member(owner, null);
		assertThat(plain.claims().getStringClaim("biz")).isEqualTo(businessId(owner));
		assertThat(plain.claims().getClaim("brole")).isNull();

		// Reading syncs the member's workspaces (none yet); personal writes stay refused.
		get("/v1/linked-accounts", plain).expectStatus().isOk().expectBody()
			.jsonPath("$.items").isEmpty()
			.jsonPath("$.workspaces").isEmpty();
		this.client.put().uri("/v1/linked-accounts/{id}", UUID.randomUUID()).headers(h -> h.setBearerAuth(plain.access()))
			.bodyValue(Map.of("label", "Work", "type", "WHATSAPP", "order", 0, "version", 1)).exchange()
			.expectStatus().isForbidden();
		delete("/v1/linked-accounts", plain).expectStatus().isForbidden();

		String license = post("/v1/licenses", plain, Map.of()).expectStatus().isOk().expectBody(String.class)
			.returnResult().getResponseBody();
		assertThat((String) JsonPath.read(license, "$.plan")).isEqualTo("business-plus");
		assertThat((Integer) JsonPath.read(license, "$.limits.devices")).isEqualTo(-1);

		Session personal = googleSignUp(randomEmail());
		get("/v1/me", personal).expectStatus().isOk().expectBody().jsonPath("$.business").isEmpty();
		assertThat(personal.claims().getClaim("biz")).isNull();
	}

}
