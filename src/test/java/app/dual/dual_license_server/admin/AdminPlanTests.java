package app.dual.dual_license_server.admin;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import app.dual.dual_license_server.billing.Plan;
import app.dual.dual_license_server.billing.PlanCatalog;
import app.dual.dual_license_server.business.AuditEvent;
import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.user.User;

/** Plans: seeded once, the catalog's reloads, and Theja Admin create and edit. */
class AdminPlanTests extends BillingTestBase {

	@Autowired
	PlanCatalog catalog;

	static Map<String, Object> limits(int linkedAccounts) {
		return Map.of("maxDevices", 3, "maxLinkedAccounts", linkedAccounts, "desktop", true, "sync", true, "loginSync", true, "appLock",
				false, "maxWorkspaces", 0, "maxLinkedAccountsPerWorkspace", 0, "includedSeats", 0);
	}

	static Map<String, Object> edit(String name, int linkedAccounts, String totpCode) {
		Map<String, Object> body = stepUp(totpCode);
		body.put("name", name);
		body.put("limits", limits(linkedAccounts));
		body.put("active", true);
		return body;
	}

	static Map<String, Object> creation(String edition, String name, String totpCode) {
		Map<String, Object> body = edit(name, 5, totpCode);
		body.put("edition", edition);
		body.put("paid", true);
		body.put("tier", 1);
		return body;
	}

	/** Creates a Personal plan with a new name and returns its code. */
	String created(Signed owner) {
		return JsonPath.read(body(post("/admin/v1/plans", owner, creation("PERSONAL", "Test " + Ids.newId(), nextCode(owner.secret())))),
				"$.code");
	}

	Plan storedPlan(String code) {
		return this.mongo.findById(code, Plan.class).block();
	}

	@Test
	void seedingAddsMissingPlansAndNeverOverwrites() {
		Query pro = Query.query(Criteria.where("_id").is("personal_pro"));
		assertThat(storedPlan("personal_pro").limits().maxLinkedAccounts()).isEqualTo(-1);
		this.mongo.updateFirst(pro, new Update().set("name", "Edited name"), Plan.class).block();
		try {
			this.catalog.afterSingletonsInstantiated(); // as the next start would
			assertThat(storedPlan("personal_pro").name()).isEqualTo("Edited name");
			assertThat(this.catalog.plan("personal_pro").orElseThrow().name()).isEqualTo("Edited name");
		}
		finally {
			this.mongo.updateFirst(pro, new Update().set("name", "Personal Pro"), Plan.class).block();
			this.catalog.reload().block();
		}
	}

	@Test
	void aDirectDatabaseChangeIsPickedUpByTheNextReload() {
		Signed owner = signedIn(StaffRole.OWNER);
		String code = created(owner);
		this.mongo.updateFirst(Query.query(Criteria.where("_id").is(code)), new Update().set("limits.maxLinkedAccounts", 77), Plan.class)
			.block();
		assertThat(this.catalog.limits(code).maxLinkedAccounts()).isEqualTo(5);
		this.catalog.reload().block();
		assertThat(this.catalog.limits(code).maxLinkedAccounts()).isEqualTo(77);
	}

	@Test
	void anOwnerCreatesAPlanWithACodeFromEditionAndName() {
		Signed owner = signedIn(StaffRole.OWNER);
		String name = "Team Max " + Ids.newId();
		String code = "business_" + name.toLowerCase().replaceAll("[^a-z0-9]+", "_");
		post("/admin/v1/plans", owner, creation("BUSINESS", name, nextCode(owner.secret()))).expectStatus().isCreated()
			.expectBody().jsonPath("$.code").isEqualTo(code).jsonPath("$.edition").isEqualTo("BUSINESS");
		assertThat(this.catalog.plan(code)).isPresent();
		post("/admin/v1/plans", owner, creation("BUSINESS", name, nextCode(owner.secret()))).expectStatus().isBadRequest();
		for (StaffRole role : List.of(StaffRole.SUPPORT, StaffRole.FINANCE, StaffRole.VIEWER)) {
			Signed other = signedIn(role);
			problem(post("/admin/v1/plans", other, creation("PERSONAL", "No " + role, nextCode(other.secret()))), 403,
					"admin-role-required");
		}
	}

	@Test
	void editingNeedsTheOwnerRoleAndStepUpAndIsAudited() {
		Signed owner = signedIn(StaffRole.OWNER);
		String uri = "/admin/v1/plans/" + created(owner);
		String code = uri.substring(uri.lastIndexOf('/') + 1);
		for (StaffRole role : List.of(StaffRole.SUPPORT, StaffRole.FINANCE, StaffRole.VIEWER)) {
			Signed other = signedIn(role);
			problem(put(uri, other, edit("Nope", 9, nextCode(other.secret()))), 403, "admin-role-required");
		}
		problem(put(uri, owner, edit("Nope", 9, "000000")), 401, "step-up-required");
		assertThat(this.catalog.limits(code).maxLinkedAccounts()).isEqualTo(5);

		put(uri, owner, edit("Renamed", 9, nextCode(owner.secret()))).expectStatus().isOk()
			.expectBody().jsonPath("$.before.limits.maxLinkedAccounts").isEqualTo(5)
			.jsonPath("$.after.limits.maxLinkedAccounts").isEqualTo(9).jsonPath("$.after.name").isEqualTo("Renamed");
		assertThat(this.catalog.limits(code).maxLinkedAccounts()).isEqualTo(9);

		AuditEvent event = this.mongo
			.findOne(Query.query(Criteria.where("action").is("plan.update").and("targetId").is(code)), AuditEvent.class).block();
		assertThat(event.actorUserId()).isEqualTo(owner.staffId());
		assertThat(event.details()).containsKeys("before", "after");
		assertThat(((Map<?, ?>) event.details().get("after")).get("name")).isEqualTo("Renamed");

		problem(put("/admin/v1/plans/personal_none", owner, edit("Gone", 9, nextCode(owner.secret()))), 404, "plan-not-found");
	}

	@Test
	void aRaisedLimitShowsInTheNextLicense() {
		Signed owner = signedIn(StaffRole.OWNER);
		String code = created(owner);
		AppUser user = personal();
		this.mongo.updateFirst(Query.query(Criteria.where("_id").is(user.userId())), new Update().set("planCode", code), User.class).block();
		post("/v1/licenses", user, new HashMap<>()).expectStatus().isOk().expectBody().jsonPath("$.limits.linkedAccounts").isEqualTo(5);
		put("/admin/v1/plans/" + code, owner, edit("Raised", 12, nextCode(owner.secret()))).expectStatus().isOk();
		post("/v1/licenses", user, new HashMap<>()).expectStatus().isOk().expectBody().jsonPath("$.limits.linkedAccounts").isEqualTo(12);
	}

}
