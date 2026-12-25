package app.dual.dual_license_server.business;

import static app.dual.dual_license_server.auth.AuthTestSupport.randomEmail;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.test.web.reactive.server.WebTestClient;

import app.dual.dual_license_server.auth.AuthTestSupport;
import app.dual.dual_license_server.billing.Plan;
import app.dual.dual_license_server.billing.PlanCatalog;
import app.dual.dual_license_server.common.PlanProperties;
import app.dual.dual_license_server.linkedaccount.LinkedAccount;
import app.dual.dual_license_server.linkedaccount.LinkedAccountRepository;
import app.dual.dual_license_server.user.User;

/** Workspaces, workspace roles, workspace linked accounts and what members sync. */
class WorkspaceTests extends BusinessTestBase {

	@Autowired
	WorkspaceMemberRepository workspaceMembers;

	@Autowired
	LinkedAccountRepository linkedAccounts;

	@Autowired
	PlanCatalog catalog;

	String businessId(Session s) {
		return this.members.findByUserId(s.userId()).block().businessId();
	}

	String workspace(Session caller, String name) {
		return JsonPath.read(post("/v1/business/workspaces", caller, Map.of("name", name)).expectStatus().isCreated()
			.expectBody(String.class).returnResult().getResponseBody(), "$.id");
	}

	Map<String, Object> account(String label, String type, String identifier) {
		Map<String, Object> body = new HashMap<>(Map.of("label", label, "type", type));
		body.put("identifier", identifier);
		return body;
	}

	String addAccount(Session caller, String workspaceId, String label, String identifier) {
		return JsonPath.read(post("/v1/business/workspaces/" + workspaceId + "/linked-accounts", caller,
				account(label, "WHATSAPP", identifier))
			.expectStatus().isCreated().expectBody(String.class).returnResult().getResponseBody(), "$.id");
	}

	void role(Session caller, String workspaceId, Session member, String role) {
		this.client.put().uri("/v1/business/workspaces/{w}/members/{u}", workspaceId, member.userId())
			.headers(h -> h.setBearerAuth(caller.access())).bodyValue(Map.of("role", role)).exchange().expectStatus().isNoContent();
	}

	/** Moves the Business to a plan of its own with this many linked accounts per workspace. */
	void planWithPerWorkspace(Session owner, int perWorkspace) {
		plan(owner, -1, perWorkspace);
	}

	/** Moves the Business to a plan of its own with these limits (-1 = unlimited). */
	void plan(Session owner, int workspaces, int perWorkspace) {
		String code = "business_" + UUID.randomUUID();
		this.mongo.insert(new Plan(code, User.Edition.BUSINESS, "Per workspace",
				new PlanProperties.Plan(-1, -1, true, true, false, workspaces, perWorkspace, 0), true, 2, null, false, Instant.now(), "test")).block();
		this.catalog.reload().block();
		this.mongo.updateFirst(Query.query(Criteria.where("_id").is(businessId(owner))), Update.update("planCode", code),
				Business.class).block();
	}

	List<String> lockedWorkspaces(Session caller) {
		return JsonPath.read(body(get("/v1/business/workspaces", caller)), "$.workspaces[?(@.locked == true)].id");
	}

	List<String> lockedAccounts(Session caller) {
		return JsonPath.read(body(get("/v1/business/linked-accounts", caller)), "$[?(@.locked == true)].id");
	}

	static void refusedAsLocked(WebTestClient.ResponseSpec spec) {
		spec.expectStatus().isEqualTo(409).expectBody().jsonPath("$.type").isEqualTo("/problems/plan-limit-locked");
	}

	String body(WebTestClient.ResponseSpec spec) {
		return spec.expectStatus().isOk().expectBody(String.class).returnResult().getResponseBody();
	}

	@Test
	void workspaceLimitFromThePlan() {
		Session owner = ownerOf("business-free", 0);
		workspace(owner, "One");
		workspace(owner, "Two");
		post("/v1/business/workspaces", owner, Map.of("name", "Three")).expectStatus().isEqualTo(409).expectBody()
			.jsonPath("$.type").isEqualTo("/problems/plan-limit")
			.jsonPath("$.limit").isEqualTo(2);
		get("/v1/business/workspaces", owner).expectBody().jsonPath("$.usage.used").isEqualTo(2).jsonPath("$.usage.limit").isEqualTo(2)
			.jsonPath("$.workspaces[0].linkedAccounts.limit").isEqualTo(5)
			.jsonPath("$.workspaces[0].allowedTypes.length()").isEqualTo(LinkedAccount.Type.values().length);
	}

	@Test
	void archiveFreesASlotAndRestoreHasRules() {
		Session owner = ownerOf("business-free", 0);
		String one = workspace(owner, "One");
		workspace(owner, "Two");
		post("/v1/business/workspaces", owner, Map.of("name", "two ")).expectStatus().isEqualTo(409)
			.expectBody().jsonPath("$.type").isEqualTo("/problems/workspace-name-taken");
		post("/v1/business/workspaces/" + one + "/archive", owner, Map.of()).expectStatus().isNoContent();
		String three = workspace(owner, "Three");
		post("/v1/business/workspaces/" + one + "/restore", owner, Map.of()).expectStatus().isEqualTo(409)
			.expectBody().jsonPath("$.type").isEqualTo("/problems/plan-limit");
		get("/v1/business/workspaces?archived=true", owner).expectBody().jsonPath("$.workspaces[0].id").isEqualTo(one);
		post("/v1/business/workspaces/" + three + "/archive", owner, Map.of()).expectStatus().isNoContent();
		post("/v1/business/workspaces/" + one + "/restore", owner, Map.of()).expectStatus().isNoContent();
		get("/v1/business/workspaces/" + one, owner).expectBody().jsonPath("$.archivedAt").isEmpty();

		this.mongo.updateFirst(Query.query(Criteria.where("_id").is(three)),
				Update.update("archivedAt", Instant.now().minus(Duration.ofDays(31))), Workspace.class).block();
		post("/v1/business/workspaces/" + one + "/archive", owner, Map.of()).expectStatus().isNoContent();
		post("/v1/business/workspaces/" + three + "/restore", owner, Map.of()).expectStatus().isEqualTo(409)
			.expectBody().jsonPath("$.type").isEqualTo("/problems/restore-window-passed");
	}

	@Test
	void roleChecks() {
		Session owner = ownerOf("business-pro", 10);
		Session admin = member(owner, "ADMIN");
		Session manager = member(owner, null);
		Session plain = member(owner, null);
		Session billing = billing(owner);
		String mine = workspace(admin, "Mine");
		String other = workspace(owner, "Other");
		role(owner, mine, manager, "MANAGER");
		role(owner, mine, plain, "MEMBER");

		assertThat((List<String>) JsonPath.read(body(get("/v1/business/workspaces", admin)), "$.workspaces[*].id")).containsExactly(mine, other);
		assertThat((List<String>) JsonPath.read(body(get("/v1/business/workspaces", manager)), "$.workspaces[*].id")).containsExactly(mine);
		get("/v1/business/workspaces", plain).expectStatus().isForbidden().expectBody().jsonPath("$.type").isEqualTo("/problems/business-role-required");
		get("/v1/business/workspaces", billing).expectStatus().isForbidden();

		patch("/v1/business/workspaces/" + mine, manager, Map.of("notes", "Bandra outlet")).expectStatus().isOk();
		patch("/v1/business/workspaces/" + other, manager, Map.of("notes", "x")).expectStatus().isForbidden();
		get("/v1/business/workspaces/" + other + "/members", manager).expectStatus().isForbidden();
		post("/v1/business/workspaces/" + other + "/linked-accounts", manager, account("A", "WHATSAPP", "1")).expectStatus().isForbidden();
		get("/v1/business/linked-accounts?workspaceId=" + other, manager).expectStatus().isForbidden();
		post("/v1/business/workspaces/" + mine + "/archive", manager, Map.of()).expectStatus().isForbidden();
		post("/v1/business/workspaces", manager, Map.of("name", "New")).expectStatus().isForbidden();
		patch("/v1/business/workspaces/" + mine, plain, Map.of("notes", "x")).expectStatus().isForbidden();
		get("/v1/business/linked-accounts", plain).expectStatus().isForbidden();
		get("/v1/business/linked-accounts", billing).expectStatus().isForbidden();

		String members = body(get("/v1/business/workspaces/" + mine + "/members", manager));
		assertThat((List<String>) JsonPath.read(members, "$[?(@.throughBusinessRole == true)].userId")).contains(owner.userId(), admin.userId());
		assertThat((List<String>) JsonPath.read(members, "$[?(@.role == 'MANAGER')].userId")).containsExactly(manager.userId());

		Session stranger = ownerOf("business-pro", 10);
		get("/v1/business/workspaces/" + mine, stranger).expectStatus().isNotFound()
			.expectBody().jsonPath("$.type").isEqualTo("/problems/workspace-not-found");
		patch("/v1/business/workspaces/" + mine, stranger, Map.of("notes", "x")).expectStatus().isNotFound();
	}

	@Test
	void workspaceMembersFollowTheRules() {
		Session owner = ownerOf("business-pro", 10);
		Session manager = member(owner, null);
		Session plain = member(owner, null);
		Session billing = billing(owner);
		String ws = JsonPath.read(post("/v1/business/workspaces", owner, Map.of("name", "Bakery", "managerUserId", manager.userId()))
			.expectStatus().isCreated().expectBody(String.class).returnResult().getResponseBody(), "$.id");
		assertThat(this.workspaceMembers.findByWorkspaceIdAndUserId(ws, manager.userId()).block().role()).isEqualTo(WorkspaceRole.MANAGER);

		role(manager, ws, plain, "MANAGER");
		this.client.put().uri("/v1/business/workspaces/{w}/members/{u}", ws, billing.userId())
			.headers(h -> h.setBearerAuth(manager.access())).bodyValue(Map.of("role", "MEMBER")).exchange()
			.expectStatus().isEqualTo(409).expectBody().jsonPath("$.type").isEqualTo("/problems/invalid-workspace-member");
		post("/v1/business/workspaces", owner, Map.of("name", "Cafe", "managerUserId", billing.userId())).expectStatus().isEqualTo(409);
		delete("/v1/business/workspaces/" + ws + "/members/" + plain.userId(), manager).expectStatus().isNoContent();
		delete("/v1/business/workspaces/" + ws + "/members/" + plain.userId(), manager).expectStatus().isNotFound();
		assertThat(this.members.findByUserId(plain.userId()).block().accessChangedAt()).isNotNull();
	}

	@Test
	void setAllWorkspaceRolesAtOnce() {
		Session owner = ownerOf("business-pro", 10);
		Session admin = member(owner, "ADMIN");
		Session plain = member(owner, null);
		String a = workspace(owner, "A");
		String b = workspace(owner, "B");
		String c = workspace(owner, "C");
		role(owner, c, plain, "MEMBER");
		String uri = "/v1/business/members/" + plain.userId() + "/workspace-roles";
		this.client.put().uri(uri).headers(h -> h.setBearerAuth(admin.access()))
			.bodyValue(List.of(Map.of("workspaceId", a, "role", "MANAGER"), Map.of("workspaceId", b, "role", "MEMBER"))).exchange()
			.expectStatus().isNoContent();
		Map<String, WorkspaceRole> roles = new HashMap<>();
		this.workspaceMembers.findByUserId(plain.userId()).toIterable().forEach(r -> roles.put(r.workspaceId(), r.role()));
		assertThat(roles).isEqualTo(Map.of(a, WorkspaceRole.MANAGER, b, WorkspaceRole.MEMBER));

		String other = workspace(ownerOf("business-pro", 10), "Theirs");
		this.client.put().uri(uri).headers(h -> h.setBearerAuth(admin.access()))
			.bodyValue(List.of(Map.of("workspaceId", other, "role", "MEMBER"))).exchange().expectStatus().isNotFound();
		this.client.put().uri(uri).headers(h -> h.setBearerAuth(plain.access())).bodyValue(List.of()).exchange().expectStatus().isForbidden();
		this.client.put().uri(uri).headers(h -> h.setBearerAuth(admin.access())).bodyValue(List.of()).exchange().expectStatus().isNoContent();
		assertThat(this.workspaceMembers.findByUserId(plain.userId()).collectList().block()).isEmpty();

		String list = body(get("/v1/business/members", owner));
		assertThat((List<?>) JsonPath.read(list, "$.members[?(@.userId == '" + plain.userId() + "')].workspaceRoles[*]")).isEmpty();
	}

	@Test
	void linkedAccountsOfAWorkspace() {
		Session owner = ownerOf("business-pro", 10);
		planWithPerWorkspace(owner, 2);
		String ws = workspace(owner, "Bakery");
		String other = workspace(owner, "Cafe");
		String id = addAccount(owner, ws, "Bakery WhatsApp", "+91 98765 43210");
		post("/v1/business/workspaces/" + ws + "/linked-accounts", owner, account("Again", "WHATSAPP", " +91 98765 43210 "))
			.expectStatus().isEqualTo(409).expectBody().jsonPath("$.type").isEqualTo("/problems/duplicate-identifier");
		addAccount(owner, other, "Cafe WhatsApp", "+91 98765 43210");
		addAccount(owner, ws, "Second", "second");
		post("/v1/business/workspaces/" + ws + "/linked-accounts", owner, account("Third", "WHATSAPP", "third"))
			.expectStatus().isEqualTo(409).expectBody().jsonPath("$.type").isEqualTo("/problems/plan-limit").jsonPath("$.limit").isEqualTo(2);

		patch("/v1/business/workspaces/" + other, owner, Map.of("allowedTypes", List.of("INSTAGRAM"))).expectStatus().isOk();
		post("/v1/business/workspaces/" + other + "/linked-accounts", owner, account("WA", "WHATSAPP", "x"))
			.expectStatus().isEqualTo(409).expectBody().jsonPath("$.type").isEqualTo("/problems/type-not-allowed");
		post("/v1/business/workspaces/" + ws + "/linked-accounts", owner, account("Bad", "CUSTOM", "x"))
			.expectStatus().isBadRequest().expectBody().jsonPath("$.errors[0].field").isEqualTo("domain");

		LinkedAccount stored = this.linkedAccounts.findById(id).block();
		assertThat(stored.identifierEnc()).startsWith("v1:").doesNotContain("98765");
		assertThat(stored.identifierHash()).isNotBlank();
		assertThat(stored.userId()).isNull();
		assertThat(stored.addedBy()).isEqualTo(owner.userId());

		String list = body(get("/v1/business/linked-accounts?workspaceId=" + ws, owner));
		assertThat((List<String>) JsonPath.read(list, "$[*].identifier")).contains("+91 98765 43210");
		assertThat((List<String>) JsonPath.read(list, "$[*].workspaceName")).containsOnly("Bakery");
		assertThat((List<String>) JsonPath.read(list, "$[*].addedByName")).containsOnly(AuthTestSupport.GOOGLE_NAME);

		patch("/v1/business/linked-accounts/" + id, owner, Map.of("identifier", "second")).expectStatus().isEqualTo(409);
		patch("/v1/business/linked-accounts/" + id, owner, Map.of("label", "Renamed")).expectStatus().isOk().expectBody()
			.jsonPath("$.label").isEqualTo("Renamed").jsonPath("$.version").isEqualTo(2);
		delete("/v1/business/linked-accounts/" + id, owner).expectStatus().isNoContent();
		LinkedAccount tombstone = this.linkedAccounts.findById(id).block();
		assertThat(tombstone.deletedAt()).isNotNull();
		assertThat(tombstone.version()).isEqualTo(3);
		delete("/v1/business/linked-accounts/" + id, owner).expectStatus().isNotFound();
		addAccount(owner, ws, "Third", "third");
		delete("/v1/business/linked-accounts/" + id, ownerOf("business-pro", 10)).expectStatus().isNotFound();
	}

	@Test
	void membersSyncTheirWorkspaces() {
		Session owner = ownerOf("business-pro", 10);
		Session plain = member(owner, null);
		String a = workspace(owner, "A");
		String b = workspace(owner, "B");
		addAccount(owner, a, "A1", "a1");
		addAccount(owner, b, "B1", "b1");
		role(owner, a, plain, "MEMBER");

		String mine = body(get("/v1/linked-accounts", plain));
		assertThat((List<String>) JsonPath.read(mine, "$.items[*].workspaceId")).containsOnly(a);
		assertThat((List<String>) JsonPath.read(mine, "$.workspaces[*].id")).containsExactly(a);
		assertThat((String) JsonPath.read(mine, "$.workspaces[0].myRole")).isEqualTo("MEMBER");
		assertThat((Integer) JsonPath.read(mine, "$.workspaces[0].linkedAccountCount")).isEqualTo(1);
		String all = body(get("/v1/linked-accounts", owner));
		assertThat((List<String>) JsonPath.read(all, "$.workspaces[*].myRole")).containsOnly("OWNER");
		assertThat((List<?>) JsonPath.read(all, "$.items")).hasSize(2);

		String since = JsonPath.read(mine, "$.serverTime");
		addAccount(owner, a, "A2", "a2");
		String changes = body(get("/v1/linked-accounts?since=" + since, plain));
		assertThat((Boolean) JsonPath.read(changes, "$.full")).isFalse();
		assertThat((List<String>) JsonPath.read(changes, "$.items[*].label")).containsExactly("A2");

		since = JsonPath.read(changes, "$.serverTime");
		delete("/v1/business/workspaces/" + a + "/members/" + plain.userId(), owner).expectStatus().isNoContent();
		String after = body(get("/v1/linked-accounts?since=" + since, plain));
		assertThat((Boolean) JsonPath.read(after, "$.full")).isTrue();
		assertThat((List<?>) JsonPath.read(after, "$.items")).isEmpty();
		assertThat((List<?>) JsonPath.read(after, "$.workspaces")).isEmpty();

		post("/v1/business/workspaces/" + b + "/archive", owner, Map.of()).expectStatus().isNoContent();
		String archived = body(get("/v1/linked-accounts", owner));
		assertThat((List<String>) JsonPath.read(archived, "$.workspaces[*].id")).containsExactly(a);

		this.client.put().uri("/v1/linked-accounts/{id}", UUID.randomUUID()).headers(h -> h.setBearerAuth(plain.access()))
			.bodyValue(Map.of("label", "Work", "type", "WHATSAPP", "order", 0, "version", 1)).exchange()
			.expectStatus().isForbidden().expectBody().jsonPath("$.type").isEqualTo("/problems/personal-only");
		delete("/v1/linked-accounts", plain).expectStatus().isForbidden();
	}

	@Test
	void businessRoleChangeMakesTheNextSyncFull() {
		Session owner = ownerOf("business-pro", 10);
		Session admin = member(owner, "ADMIN");
		String own = workspace(owner, "Own");
		String other = workspace(owner, "Other");
		addAccount(owner, own, "Own1", "own1");
		addAccount(owner, other, "Other1", "other1");
		role(owner, own, admin, "MEMBER");
		String before = body(get("/v1/linked-accounts", admin));
		assertThat((List<String>) JsonPath.read(before, "$.workspaces[*].id")).containsExactly(own, other);

		patch("/v1/business/members/" + admin.userId(), owner, roleBody(null)).expectStatus().isNoContent();
		String after = body(get("/v1/linked-accounts?since=" + JsonPath.read(before, "$.serverTime"), admin));
		assertThat((Boolean) JsonPath.read(after, "$.full")).isTrue();
		assertThat((List<String>) JsonPath.read(after, "$.workspaces[*].id")).containsExactly(own);
		assertThat((List<String>) JsonPath.read(after, "$.items[*].workspaceId")).containsOnly(own);

		// Transfer-owner changes two roles: both members' next sync is full.
		Session newOwner = member(owner, "ADMIN");
		String ownerSync = body(get("/v1/linked-accounts", owner));
		String newOwnerSync = body(get("/v1/linked-accounts", newOwner));
		post("/v1/business/transfer-owner", owner, Map.of("userId", newOwner.userId())).expectStatus().isNoContent();
		assertThat((Boolean) JsonPath.read(body(get("/v1/linked-accounts?since=" + JsonPath.read(ownerSync, "$.serverTime"), owner)),
				"$.full")).isTrue();
		assertThat((Boolean) JsonPath.read(body(get("/v1/linked-accounts?since=" + JsonPath.read(newOwnerSync, "$.serverTime"),
				newOwner)), "$.full")).isTrue();
	}

	@Test
	void inviteWorkspaceRolesConsoleManagersAndRemoval() {
		Session owner = ownerOf("business-pro", 10);
		String a = workspace(owner, "A");
		String b = workspace(owner, "B");
		String email = randomEmail();
		Map<String, Object> body = new HashMap<>();
		body.put("emails", List.of(email));
		body.put("workspaceRoles", List.of(Map.of("workspaceId", a, "role", "MANAGER"), Map.of("workspaceId", b, "role", "MEMBER")));
		post("/v1/business/invites", owner, body).expectStatus().isOk();
		Map<String, Object> billingBody = new HashMap<>(body);
		billingBody.put("emails", List.of(randomEmail()));
		billingBody.put("businessRole", "BILLING");
		post("/v1/business/invites", owner, billingBody).expectStatus().isEqualTo(409);
		post("/v1/business/workspaces/" + b + "/archive", owner, Map.of()).expectStatus().isNoContent();

		Session manager = consoleSignUp(email);
		Map<String, WorkspaceRole> roles = new HashMap<>();
		this.workspaceMembers.findByUserId(manager.userId()).toIterable().forEach(r -> roles.put(r.workspaceId(), r.role()));
		assertThat(roles).isEqualTo(Map.of(a, WorkspaceRole.MANAGER));
		consoleSignIn(email);
		String list = body(get("/v1/business/members", owner));
		assertThat((List<String>) JsonPath.read(list, "$.members[?(@.userId == '" + manager.userId() + "')].workspaceRoles[*].name"))
			.containsExactly("A");

		Session plain = member(owner, null);
		start(plain.email(), "SIGN_IN", "CONSOLE").expectStatus().isForbidden();

		post("/v1/business/members/" + manager.userId() + "/suspend", owner, Map.of("reason", "Leave")).expectStatus().isNoContent();
		assertThat(this.workspaceMembers.findByUserId(manager.userId()).collectList().block()).hasSize(1);
		post("/v1/business/members/" + manager.userId() + "/remove", owner, Map.of()).expectStatus().isNoContent();
		assertThat(this.workspaceMembers.findByUserId(manager.userId()).collectList().block()).isEmpty();
	}

	@Test
	void aDowngradeLocksTheNewestWorkspacesAndAccounts() {
		Session owner = ownerOf("business-pro", 10);
		String a = workspace(owner, "A");
		String b = workspace(owner, "B");
		String c = workspace(owner, "C");
		addAccount(owner, a, "A1", "a1");
		addAccount(owner, a, "A2", "a2");
		String a3 = addAccount(owner, a, "A3", "a3");
		addAccount(owner, b, "B1", "b1");
		String c1 = addAccount(owner, c, "C1", "c1");
		String c2 = addAccount(owner, c, "C2", "c2");
		assertThat(lockedWorkspaces(owner)).isEmpty(); // business-pro: both limits are -1
		assertThat(lockedAccounts(owner)).isEmpty();

		plan(owner, 2, 2);
		assertThat(lockedWorkspaces(owner)).containsExactly(c);
		// C holds only two, but a locked workspace locks all of them.
		assertThat(lockedAccounts(owner)).containsExactlyInAnyOrder(a3, c1, c2);
		get("/v1/business/workspaces/" + c, owner).expectStatus().isOk().expectBody().jsonPath("$.locked").isEqualTo(true);
		assertThat((List<String>) JsonPath.read(body(get("/v1/business/stats", owner)), "$.perWorkspace[?(@.locked == true)].workspaceId"))
			.containsExactly(c);

		plan(owner, -1, 2);
		assertThat(lockedWorkspaces(owner)).isEmpty();
		assertThat(lockedAccounts(owner)).containsExactly(a3);
		plan(owner, 2, -1);
		assertThat(lockedWorkspaces(owner)).containsExactly(c);
		assertThat(lockedAccounts(owner)).containsExactlyInAnyOrder(c1, c2);
		plan(owner, -1, -1);
		assertThat(lockedWorkspaces(owner)).isEmpty();
		assertThat(lockedAccounts(owner)).isEmpty();
	}

	@Test
	void lockedItemsRefuseChanges() {
		Session owner = ownerOf("business-pro", 10);
		Session plain = member(owner, null);
		Session other = member(owner, null);
		String a = workspace(owner, "A");
		String b = workspace(owner, "B");
		String a1 = addAccount(owner, a, "A1", "a1");
		String a2 = addAccount(owner, a, "A2", "a2");
		String b1 = addAccount(owner, b, "B1", "b1");
		role(owner, b, plain, "MEMBER");
		plan(owner, 1, 1);

		refusedAsLocked(patch("/v1/business/workspaces/" + b, owner, Map.of("notes", "x")));
		refusedAsLocked(post("/v1/business/workspaces/" + b + "/linked-accounts", owner, account("B2", "WHATSAPP", "b2")));
		refusedAsLocked(put("/v1/business/workspaces/" + b + "/members/" + other.userId(), owner, Map.of("role", "MEMBER")));
		refusedAsLocked(post("/v1/business/invites", owner, Map.of("emails", List.of(randomEmail()), "workspaceRoles",
				List.of(Map.of("workspaceId", b, "role", "MEMBER")))));
		refusedAsLocked(patch("/v1/business/linked-accounts/" + a2, owner, Map.of("label", "x")));
		refusedAsLocked(patch("/v1/business/linked-accounts/" + b1, owner, Map.of("label", "x")));
		refusedAsLocked(put("/v1/linked-accounts/" + a2 + "/device", owner, Map.of()));
		refusedAsLocked(put("/v1/linked-accounts/" + b1 + "/device", plain, Map.of()));

		patch("/v1/business/workspaces/" + a, owner, Map.of("notes", "x")).expectStatus().isOk();
		patch("/v1/business/linked-accounts/" + a1, owner, Map.of("label", "x")).expectStatus().isOk();
		put("/v1/linked-accounts/" + a1 + "/device", owner, Map.of()).expectStatus().isNoContent();
		delete("/v1/linked-accounts/" + a2 + "/device", owner).expectStatus().isNoContent();
	}

	@Test
	void setRolesKeepsAnUnchangedRoleInALockedWorkspace() {
		Session owner = ownerOf("business-pro", 10);
		Session plain = member(owner, null);
		String a = workspace(owner, "A");
		String b = workspace(owner, "B");
		role(owner, b, plain, "MEMBER");
		plan(owner, 1, -1);
		String uri = "/v1/business/members/" + plain.userId() + "/workspace-roles";

		refusedAsLocked(put(uri, owner, List.of(Map.of("workspaceId", b, "role", "MANAGER"))));
		put(uri, owner, List.of(Map.of("workspaceId", a, "role", "MEMBER"), Map.of("workspaceId", b, "role", "MEMBER")))
			.expectStatus().isNoContent();
		assertThat(this.workspaceMembers.findByUserId(plain.userId()).map(WorkspaceMember::workspaceId).collectList().block())
			.containsExactlyInAnyOrder(a, b);
		put(uri, owner, List.of(Map.of("workspaceId", a, "role", "MEMBER"))).expectStatus().isNoContent();
		refusedAsLocked(put(uri, owner, List.of(Map.of("workspaceId", b, "role", "MEMBER"))));
	}

	@Test
	void deletingOrArchivingUnlocksTheNext() {
		Session owner = ownerOf("business-pro", 10);
		String a = workspace(owner, "A");
		String b = workspace(owner, "B");
		String c = workspace(owner, "C");
		String a1 = addAccount(owner, a, "A1", "a1");
		String a2 = addAccount(owner, a, "A2", "a2");
		String a3 = addAccount(owner, a, "A3", "a3");
		String b1 = addAccount(owner, b, "B1", "b1");
		plan(owner, 1, 1);
		assertThat(lockedWorkspaces(owner)).containsExactlyInAnyOrder(b, c);
		assertThat(lockedAccounts(owner)).containsExactlyInAnyOrder(a2, a3, b1);

		delete("/v1/business/linked-accounts/" + a1, owner).expectStatus().isNoContent();
		assertThat(lockedAccounts(owner)).containsExactlyInAnyOrder(a3, b1);
		delete("/v1/business/linked-accounts/" + a3, owner).expectStatus().isNoContent(); // a locked one can go too
		assertThat(lockedAccounts(owner)).containsExactly(b1);

		post("/v1/business/workspaces/" + a + "/archive", owner, Map.of()).expectStatus().isNoContent();
		assertThat(lockedWorkspaces(owner)).containsExactly(c);
		assertThat(lockedAccounts(owner)).isEmpty();
		post("/v1/business/workspaces/" + c + "/archive", owner, Map.of()).expectStatus().isNoContent();
		assertThat(lockedWorkspaces(owner)).isEmpty();
	}

	@Test
	void aRestrictedBusinessIsLockedToTheFreeLimits() {
		Session owner = ownerOf("business-pro", 10);
		workspace(owner, "A");
		workspace(owner, "B");
		String c = workspace(owner, "C");
		Query business = Query.query(Criteria.where("_id").is(businessId(owner)));
		this.mongo.updateFirst(business, Update.update("status", Business.Status.RESTRICTED), Business.class).block();
		assertThat(lockedWorkspaces(owner)).containsExactly(c); // business-free allows two
		get("/v1/business", owner).expectStatus().isOk().expectBody().jsonPath("$.limits.workspaces").isEqualTo(2);
		this.mongo.updateFirst(business, Update.update("status", Business.Status.GRACE), Business.class).block();
		assertThat(lockedWorkspaces(owner)).isEmpty();
	}

	@Test
	void everySyncCarriesTheWholeLockState() {
		Session owner = ownerOf("business-pro", 10);
		Session plain = member(owner, null);
		String a = workspace(owner, "A");
		String b = workspace(owner, "B");
		String c = workspace(owner, "C");
		String a1 = addAccount(owner, a, "A1", "a1");
		String a2 = addAccount(owner, a, "A2", "a2");
		addAccount(owner, b, "B1", "b1");
		String b2 = addAccount(owner, b, "B2", "b2");
		String c1 = addAccount(owner, c, "C1", "c1");
		role(owner, a, plain, "MEMBER");
		role(owner, c, plain, "MEMBER");
		String first = body(get("/v1/linked-accounts", plain));
		assertThat((List<?>) JsonPath.read(first, "$.lockedLinkedAccountIds")).isEmpty();

		plan(owner, 2, 1);
		String delta = body(get("/v1/linked-accounts?since=" + JsonPath.read(first, "$.serverTime"), plain));
		assertThat((Boolean) JsonPath.read(delta, "$.full")).isFalse();
		assertThat((List<?>) JsonPath.read(delta, "$.items")).isEmpty();
		assertThat((List<String>) JsonPath.read(delta, "$.workspaces[?(@.locked == false)].id")).containsExactly(a);
		assertThat((List<String>) JsonPath.read(delta, "$.workspaces[?(@.locked == true)].id")).containsExactly(c);
		// B2 is locked as well, but this member can't use B.
		assertThat((List<String>) JsonPath.read(delta, "$.lockedLinkedAccountIds")).containsExactlyInAnyOrder(a2, c1);

		String full = body(get("/v1/linked-accounts", plain));
		assertThat((List<String>) JsonPath.read(full, "$.items[?(@.locked == false)].id")).containsExactly(a1);
		assertThat((List<String>) JsonPath.read(full, "$.items[?(@.locked == true)].id")).containsExactlyInAnyOrder(a2, c1);
		assertThat((List<String>) JsonPath.read(body(get("/v1/linked-accounts", owner)), "$.lockedLinkedAccountIds"))
			.containsExactlyInAnyOrder(a2, b2, c1);
	}

}
