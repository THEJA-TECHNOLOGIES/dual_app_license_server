package app.dual.dual_license_server.business;

import static app.dual.dual_license_server.auth.AuthTestSupport.randomEmail;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import app.dual.dual_license_server.billing.Plan;
import app.dual.dual_license_server.billing.PlanCatalog;
import app.dual.dual_license_server.common.PlanProperties;
import app.dual.dual_license_server.user.User;

/** The Business policy: endpoints, enforcement and what members get. */
class PolicyTests extends BusinessTestBase {

	@Autowired
	PlanCatalog catalog;

	/** Stores a new plan with App Lock on or off; returns its code. */
	String planWithAppLock(User.Edition edition, boolean appLock) {
		return planWithAppLock(edition, appLock, -1);
	}

	String planWithAppLock(User.Edition edition, boolean appLock, int maxDevices) {
		String code = edition.name().toLowerCase() + "_" + UUID.randomUUID();
		this.mongo.insert(new Plan(code, edition, "App Lock " + appLock,
				new PlanProperties.Plan(maxDevices, -1, true, true, false, appLock, -1, -1, 0), true, 2, null, false, Instant.now(), "test")).block();
		this.catalog.reload().block();
		return code;
	}

	/** Moves the caller's Business (not its members' plan codes) to {@code planCode}. */
	void onPlan(Session owner, String planCode) {
		String id = this.members.findByUserId(owner.userId()).block().businessId();
		this.mongo.updateFirst(Query.query(Criteria.where("_id").is(id)), Update.update("planCode", planCode), Business.class).block();
	}

	Object licensedLock(Session member) throws Exception {
		String license = post("/v1/licenses", member, Map.of()).expectStatus().isOk().expectBody(String.class).returnResult()
			.getResponseBody();
		return SignedJWT.parse(JsonPath.read(license, "$.license")).getJWTClaimsSet().getJSONObjectClaim("pol").get("requireLock");
	}

	static Map<String, Object> policy(boolean lock, List<String> types, Integer max) {
		Map<String, Object> body = new HashMap<>(Map.of("requireLock", lock, "allowedTypes", types));
		body.put("maxDevicesPerMember", max);
		return body;
	}

	@Test
	void adminsReadAndReplaceThePolicyWithinBounds() {
		Session owner = ownerOf("business-free", 0);
		get("/v1/business/policy", owner).expectStatus().isOk().expectBody()
			.jsonPath("$.requireLock").isEqualTo(false)
			.jsonPath("$.allowedTypes.length()").isEqualTo(5)
			.jsonPath("$.maxDevicesPerMember").isEmpty();
		onPlan(owner, planWithAppLock(User.Edition.BUSINESS, true, 1));
		put("/v1/business/policy", owner, policy(true, List.of("WHATSAPP"), 2)).expectStatus().isBadRequest()
			.expectBody().jsonPath("$.errors[0].field").isEqualTo("maxDevicesPerMember");
		put("/v1/business/policy", owner, policy(true, List.of("WHATSAPP"), 0)).expectStatus().isBadRequest();
		put("/v1/business/policy", owner, policy(true, List.of(), null)).expectStatus().isBadRequest();
		put("/v1/business/policy", owner, policy(true, List.of("WHATSAPP"), 1)).expectStatus().isOk().expectBody()
			.jsonPath("$.requireLock").isEqualTo(true).jsonPath("$.maxDevicesPerMember").isEqualTo(1);

		Session pro = ownerOf("business-pro", 10);
		Session admin = member(pro, "ADMIN");
		put("/v1/business/policy", admin, policy(false, List.of("WHATSAPP"), 50)).expectStatus().isOk();
		Session plain = member(pro, null);
		get("/v1/business/policy", plain).expectStatus().isForbidden();
		put("/v1/business/policy", plain, policy(false, List.of("WHATSAPP"), null)).expectStatus().isForbidden()
			.expectBody().jsonPath("$.type").isEqualTo("/problems/business-role-required");
		get("/v1/business/policy", billing(pro)).expectStatus().isForbidden();
	}

	@Test
	void allowedTypesBlockOnlyNewLinkedAccounts() {
		Session owner = ownerOf("business-pro", 10);
		String ws = JsonPath.read(post("/v1/business/workspaces", owner, Map.of("name", "Bakery")).expectStatus().isCreated()
			.expectBody(String.class).returnResult().getResponseBody(), "$.id");
		post("/v1/business/workspaces/" + ws + "/linked-accounts", owner, Map.of("label", "WA", "type", "WHATSAPP"))
			.expectStatus().isCreated();
		put("/v1/business/policy", owner, policy(false, List.of("INSTAGRAM"), null)).expectStatus().isOk();

		post("/v1/business/workspaces/" + ws + "/linked-accounts", owner, Map.of("label", "WA2", "type", "WHATSAPP"))
			.expectStatus().isEqualTo(409).expectBody().jsonPath("$.type").isEqualTo("/problems/type-not-allowed");
		post("/v1/business/workspaces/" + ws + "/linked-accounts", owner, Map.of("label", "IG", "type", "INSTAGRAM"))
			.expectStatus().isCreated();
		get("/v1/business/linked-accounts?workspaceId=" + ws, owner).expectBody().jsonPath("$.length()").isEqualTo(2);
		get("/v1/business/workspaces/" + ws, owner).expectBody().jsonPath("$.allowedTypes.length()").isEqualTo(5);

		post("/v1/business/workspaces", owner, Map.of("name", "Cafe", "allowedTypes", List.of("WHATSAPP"))).expectStatus().isBadRequest()
			.expectBody().jsonPath("$.errors[0].field").isEqualTo("allowedTypes");
		post("/v1/business/workspaces", owner, Map.of("name", "Cafe")).expectStatus().isCreated().expectBody()
			.jsonPath("$.allowedTypes").isEqualTo(List.of("INSTAGRAM"));
		patch("/v1/business/workspaces/" + ws, owner, Map.of("allowedTypes", List.of("WHATSAPP"))).expectStatus().isBadRequest();
	}

	@Test
	void memberDeviceLimitIsTheSmallerNumber() {
		Session owner = ownerOf("business-pro", 10);
		Session plain = member(owner, null);
		put("/v1/business/policy", owner, policy(false, List.of("WHATSAPP"), 1)).expectStatus().isOk();
		google(plain.email(), "SIGN_IN", "install-a", null).expectStatus().isOk();
		google(plain.email(), "SIGN_IN", "install-b", null).expectStatus().isEqualTo(409).expectBody()
			.jsonPath("$.type").isEqualTo("/problems/device-limit")
			.jsonPath("$.devices.length()").isEqualTo(1);
		// Raising it again lets the second device in; lowering it signed nobody out.
		put("/v1/business/policy", owner, policy(false, List.of("WHATSAPP"), 2)).expectStatus().isOk();
		google(plain.email(), "SIGN_IN", "install-b", null).expectStatus().isOk();
		put("/v1/business/policy", owner, policy(false, List.of("WHATSAPP"), 1)).expectStatus().isOk();
		get("/v1/me", plain).expectStatus().isOk();
	}

	@Test
	void membersGetThePolicyAndPersonalTokensDoNot() throws Exception {
		Session owner = ownerOf("business-plus", 10);
		Session plain = member(owner, null);
		onPlan(owner, planWithAppLock(User.Edition.BUSINESS, true));
		put("/v1/business/policy", owner, policy(true, List.of("WHATSAPP", "INSTAGRAM"), 3)).expectStatus().isOk();
		String license = post("/v1/licenses", plain, Map.of()).expectStatus().isOk().expectBody(String.class).returnResult()
			.getResponseBody();
		Map<String, Object> pol = SignedJWT.parse(JsonPath.read(license, "$.license")).getJWTClaimsSet().getJSONObjectClaim("pol");
		assertThat(pol).containsEntry("requireLock", true).containsEntry("allowedTypes", List.of("INSTAGRAM", "WHATSAPP"));
		get("/v1/me", plain).expectStatus().isOk().expectBody()
			.jsonPath("$.business.policy.requireLock").isEqualTo(true)
			.jsonPath("$.business.policy.maxDevicesPerMember").isEqualTo(3)
			.jsonPath("$.business.policy.allowedTypes.length()").isEqualTo(2);

		Session personal = googleSignUp(randomEmail());
		String personalLicense = post("/v1/licenses", personal, Map.of()).expectStatus().isOk().expectBody(String.class)
			.returnResult().getResponseBody();
		assertThat(SignedJWT.parse(JsonPath.read(personalLicense, "$.license")).getJWTClaimsSet().getClaim("pol")).isNull();
	}

	@Test
	void appLockFollowsThePlan() {
		Session personal = googleSignUp(randomEmail());
		Session owner = ownerOf("business-pro", 10);
		Session plain = member(owner, null);
		for (boolean appLock : List.of(true, false)) {
			this.users.save(this.users.findById(personal.userId()).block().withPlanCode(planWithAppLock(User.Edition.PERSONAL, appLock))).block();
			get("/v1/me", personal).expectStatus().isOk().expectBody().jsonPath("$.appLock").isEqualTo(appLock);

			String code = planWithAppLock(User.Edition.BUSINESS, appLock);
			Business business = this.businesses.findById(this.members.findByUserId(owner.userId()).block().businessId()).block();
			this.businesses.save(business.withPlanCode(code)).block();
			this.mongo.updateMulti(Query.query(Criteria.where("_id").in(owner.userId(), plain.userId())), Update.update("planCode", code),
					User.class).block();
			get("/v1/me", plain).expectStatus().isOk().expectBody().jsonPath("$.appLock").isEqualTo(appLock);
			get("/v1/business", owner).expectStatus().isOk().expectBody().jsonPath("$.limits.appLock").isEqualTo(appLock);
		}
	}

	@Test
	void anOldPlanCodeIsShownAsTheRenamedPlan() {
		Session personal = googleSignUp(randomEmail());
		this.users.save(this.users.findById(personal.userId()).block().withPlanCode("pro")).block();
		// Tests store the old codes too; production has only the renamed ones.
		Plan old = this.mongo.findById("pro", Plan.class).block();
		this.mongo.remove(old).block();
		this.catalog.reload().block();
		try {
			get("/v1/me", personal).expectStatus().isOk().expectBody().jsonPath("$.planCode").isEqualTo("personal_pro")
				.jsonPath("$.limits.linkedAccounts").isEqualTo(-1);
			post("/v1/licenses", personal, Map.of()).expectStatus().isOk().expectBody().jsonPath("$.plan").isEqualTo("personal_pro");
			assertThat(this.users.findById(personal.userId()).block().planCode()).isEqualTo("pro");
		}
		finally {
			this.mongo.insert(old).block();
			this.catalog.reload().block();
		}
	}

	@Test
	void theLockAppliesOnlyWhileThePlanHasAppLock() throws Exception {
		Session owner = ownerOf("business-pro", 10);
		Session plain = member(owner, null);
		String with = planWithAppLock(User.Edition.BUSINESS, true);
		get("/v1/business/policy", owner).expectStatus().isOk().expectBody().jsonPath("$.planAllowsAppLock").isEqualTo(false);
		put("/v1/business/policy", owner, policy(true, List.of("WHATSAPP"), null)).expectStatus().isBadRequest().expectBody()
			.jsonPath("$.errors[0].field").isEqualTo("requireLock")
			.jsonPath("$.errors[0].message").isEqualTo("Your plan doesn't include App Lock");

		onPlan(owner, with);
		put("/v1/business/policy", owner, policy(true, List.of("WHATSAPP"), null)).expectStatus().isOk().expectBody()
			.jsonPath("$.requireLock").isEqualTo(true).jsonPath("$.planAllowsAppLock").isEqualTo(true);
		assertThat(licensedLock(plain)).isEqualTo(true);

		// After a downgrade it stops everywhere, the other fields still save, and the stored choice stays.
		onPlan(owner, planWithAppLock(User.Edition.BUSINESS, false));
		assertThat(licensedLock(plain)).isEqualTo(false);
		get("/v1/me", plain).expectStatus().isOk().expectBody().jsonPath("$.business.policy.requireLock").isEqualTo(false);
		put("/v1/business/policy", owner, policy(false, List.of("INSTAGRAM"), 2)).expectStatus().isOk().expectBody()
			.jsonPath("$.requireLock").isEqualTo(false).jsonPath("$.maxDevicesPerMember").isEqualTo(2);
		onPlan(owner, with);
		get("/v1/business/policy", owner).expectStatus().isOk().expectBody().jsonPath("$.requireLock").isEqualTo(true);

		// Turned off by an admin: members' next license no longer asks for it.
		put("/v1/business/policy", owner, policy(false, List.of("WHATSAPP"), null)).expectStatus().isOk();
		assertThat(licensedLock(plain)).isEqualTo(false);
	}

}
