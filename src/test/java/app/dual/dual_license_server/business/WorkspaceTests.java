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
import app.dual.dual_license_server.linkedaccount.LinkedAccount;
import app.dual.dual_license_server.linkedaccount.LinkedAccountRepository;

/** Workspaces, workspace roles, workspace linked accounts and what members sync. */
class WorkspaceTests extends BusinessTestBase {

	@Autowired
	WorkspaceMemberRepository workspaceMembers;

	@Autowired
	LinkedAccountRepository linkedAccounts;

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

	void overrides(Session owner, Integer workspaces, Integer perWorkspace) {
		this.mongo.updateFirst(Query.query(Criteria.where("_id").is(businessId(owner))),
				Update.update("limitOverrides", new Business.LimitOverrides(workspaces, perWorkspace)), Business.class).block();
	}

	String body(WebTestClient.ResponseSpec spec) {
		return spec.expectStatus().isOk().expectBody(String.class).returnResult().getResponseBody();
	}

	@Test
	void workspaceLimitFromThePlanAndTheOverride() {
		Session owner = ownerOf("business-free", 0);
		workspace(owner, "One");
		workspace(owner, "Two");
		post("/v1/business/workspaces", owner, Map.of("name", "Three")).expectStatus().isEqualTo(409).expectBody()
			.jsonPath("$.type").isEqualTo("/problems/plan-limit")
			.jsonPath("$.limit").isEqualTo(2);
		overrides(owner, 3, null);
		workspace(owner, "Three");
		get("/v1/business/workspaces", owner).expectBody().jsonPath("$.usage.used").isEqualTo(3).jsonPath("$.usage.limit").isEqualTo(3)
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
		overrides(owner, 5, null);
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
		overrides(owner, null, 2);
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

}
