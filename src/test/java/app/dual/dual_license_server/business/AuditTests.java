package app.dual.dual_license_server.business;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;

/** The Business audit log: what each action records, listing, filters and CSV export. */
class AuditTests extends BusinessTestBase {

	static final String IDENTIFIER = "acme_support_desk";

	String body(String uri, Session s) {
		return get(uri, s).expectStatus().isOk().expectBody(String.class).returnResult().getResponseBody();
	}

	String id(String json) {
		return JsonPath.read(json, "$.id");
	}

	String created(String uri, Session s, Object body) {
		return id(post(uri, s, body).expectStatus().isCreated().expectBody(String.class).returnResult().getResponseBody());
	}

	List<Map<String, Object>> events(Session s, String query) {
		return JsonPath.read(body("/v1/business/audit?size=100" + query, s), "$.items");
	}

	Map<String, Object> only(List<Map<String, Object>> events, String action) {
		List<Map<String, Object>> found = events.stream().filter(e -> action.equals(e.get("action"))).toList();
		assertThat(found).as(action).hasSize(1);
		return found.get(0);
	}

	@Test
	void everyActionWritesOneEventWithActorRoleTargetAndWorkspace() {
		Session owner = ownerOf("business-pro", 10);
		Session admin = member(owner, "ADMIN");
		Session plain = member(admin, null);
		String outsider = "someone@example.com";
		invite(owner, List.of(outsider), null).expectStatus().isOk();
		String inviteId = JsonPath.read(body("/v1/business/members", owner), "$.invites[0].id");
		delete("/v1/business/invites/" + inviteId, owner).expectStatus().isNoContent();
		patch("/v1/business", owner, Map.of("name", "Acme Two")).expectStatus().isOk();
		put("/v1/business/policy", owner, PolicyTests.policy(false, List.of("WHATSAPP", "INSTAGRAM"), null)).expectStatus().isOk();
		String ws = created("/v1/business/workspaces", owner, Map.of("name", "Bakery"));
		patch("/v1/business/workspaces/" + ws, owner, Map.of("notes", "Main shop")).expectStatus().isOk();
		put("/v1/business/workspaces/" + ws + "/members/" + plain.userId(), owner, Map.of("role", "MEMBER")).expectStatus()
			.is2xxSuccessful();
		delete("/v1/business/workspaces/" + ws + "/members/" + plain.userId(), owner).expectStatus().is2xxSuccessful();
		String account = created("/v1/business/workspaces/" + ws + "/linked-accounts", owner,
				Map.of("label", "Support WA", "type", "WHATSAPP", "identifier", IDENTIFIER));
		patch("/v1/business/linked-accounts/" + account, owner, Map.of("label", "Support")).expectStatus().isOk();
		delete("/v1/business/linked-accounts/" + account, owner).expectStatus().isNoContent();
		post("/v1/business/workspaces/" + ws + "/archive", owner, Map.of()).expectStatus().is2xxSuccessful();
		post("/v1/business/workspaces/" + ws + "/restore", owner, Map.of()).expectStatus().is2xxSuccessful();
		patch("/v1/business/members/" + plain.userId(), owner, roleBody("ADMIN")).expectStatus().isNoContent();
		patch("/v1/business/members/" + plain.userId(), owner, roleBody(null)).expectStatus().isNoContent();
		Session second = googleSignIn(plain.email(), "install-b");
		post("/v1/business/members/" + plain.userId() + "/devices/" + second.deviceId() + "/sign-out", owner, Map.of())
			.expectStatus().isNoContent();
		post("/v1/business/members/" + plain.userId() + "/sign-out-all", owner, Map.of()).expectStatus().isNoContent();
		googleSignIn(plain.email(), "install-c");
		post("/v1/business/members/" + plain.userId() + "/wipe", owner, Map.of()).expectStatus().isOk();
		post("/v1/business/members/" + plain.userId() + "/suspend", owner, Map.of("reason", "On leave")).expectStatus().isNoContent();
		post("/v1/business/members/" + plain.userId() + "/resume", owner, Map.of()).expectStatus().isNoContent();
		post("/v1/business/transfer-owner", owner, Map.of("userId", admin.userId())).expectStatus().isNoContent();
		post("/v1/business/members/" + plain.userId() + "/remove", admin, Map.of("reason", "Left")).expectStatus().isNoContent();

		List<Map<String, Object>> events = events(admin, "");
		Set<String> actions = new HashSet<>(events.stream().map(e -> (String) e.get("action")).toList());
		assertThat(actions).containsExactlyInAnyOrder("invite.send", "invite.revoke", "member.join", "member.role-change",
				"member.suspend", "member.resume", "member.remove", "member.sign-out-all", "member.device-sign-out",
				"member.wipe", "owner.transfer", "business.update", "policy.update", "workspace.create", "workspace.update",
				"workspace.archive", "workspace.restore", "workspace.member-set", "workspace.member-remove", "account.add",
				"account.update", "account.remove");
		assertThat(events.stream().filter(e -> "invite.send".equals(e.get("action")))).hasSize(3);
		assertThat(events.stream().filter(e -> "member.join".equals(e.get("action")))).hasSize(3);
		assertThat(events.stream().filter(e -> "member.role-change".equals(e.get("action")))).hasSize(2);
		assertThat(events.get(0).get("action")).isEqualTo("member.remove");

		Map<String, Object> add = only(events, "account.add");
		assertThat(add).containsEntry("actorUserId", owner.userId())
			.containsEntry("actorRole", "OWNER")
			.containsEntry("targetType", "LINKED_ACCOUNT")
			.containsEntry("targetId", account)
			.containsEntry("targetLabel", "Support WA")
			.containsEntry("workspaceId", ws)
			.containsEntry("workspaceName", "Bakery")
			.containsEntry("deviceLabel", "Dual App · Android")
			.containsEntry("details", Map.of("type", "WHATSAPP"));
		assertThat((String) add.get("ip")).isNotBlank();
		Map<String, Object> remove = only(events, "member.remove");
		assertThat(remove).containsEntry("actorUserId", admin.userId()).containsEntry("actorRole", "OWNER")
			.containsEntry("targetId", plain.userId()).containsEntry("reason", "Left");
		assertThat(only(events, "member.suspend")).containsEntry("reason", "On leave").containsEntry("targetType", "MEMBER");
		assertThat(only(events, "owner.transfer")).containsEntry("actorRole", "ADMIN").containsEntry("targetId", admin.userId());
		assertThat(only(events, "member.wipe")).containsEntry("details", Map.of("devices", 1));
		assertThat(only(events, "member.device-sign-out")).containsEntry("details", Map.of("device", "Dual App · Android"));
		assertThat(only(events, "workspace.member-set")).containsEntry("workspaceId", ws).containsEntry("targetId", plain.userId());
		assertThat(events.stream().filter(e -> "member.join".equals(e.get("action")) && plain.userId().equals(e.get("actorUserId"))))
			.singleElement()
			.satisfies(join -> assertThat(join).containsEntry("actorRole", "MEMBER").containsEntry("targetId", plain.userId()));
		assertThat(events.stream().filter(e -> "invite.send".equals(e.get("action"))).map(e -> (String) e.get("targetLabel")))
			.noneMatch(label -> label.equals(outsider));

		// Never the identifier, anywhere in the stored events.
		String businessId = JsonPath.read(body("/v1/business", admin), "$.id");
		String stored = this.mongo.find(Query.query(Criteria.where("businessId").is(businessId)), AuditEvent.class)
			.collectList()
			.block()
			.toString();
		assertThat(stored).doesNotContain(IDENTIFIER).doesNotContain("acme_support");
	}

	@Test
	void managersAreRecordedAsManagers() {
		Session owner = ownerOf("business-pro", 10);
		Session manager = member(owner, null);
		String ws = created("/v1/business/workspaces", owner, Map.of("name", "Cafe", "managerUserId", manager.userId()));
		created("/v1/business/workspaces/" + ws + "/linked-accounts", manager, Map.of("label", "IG", "type", "INSTAGRAM"));
		assertThat(only(events(owner, "&action=account.add"), "account.add")).containsEntry("actorRole", "MANAGER")
			.containsEntry("actorUserId", manager.userId());
		assertThat(only(events(owner, "&action=workspace.member-set"), "workspace.member-set"))
			.containsEntry("details", Map.of("role", "MANAGER"));
	}

	@Test
	void filtersWindowAndPaging() {
		Session owner = ownerOf("business-pro", 10);
		Session plain = member(owner, null);
		String bakery = created("/v1/business/workspaces", owner, Map.of("name", "Bakery"));
		created("/v1/business/workspaces", owner, Map.of("name", "Cafe"));
		put("/v1/business/workspaces/" + bakery + "/members/" + plain.userId(), owner, Map.of("role", "MANAGER")).expectStatus()
			.is2xxSuccessful();
		String businessId = JsonPath.read(body("/v1/business", owner), "$.id");
		Instant old = Instant.now().minus(400, ChronoUnit.DAYS);
		this.mongo.insert(AuditEvent.builder().id("old-" + businessId).businessId(businessId).actorUserId(owner.userId())
			.actorName("Old").actorRole("OWNER").action("business.update").targetType("BUSINESS").createdAt(old).build()).block();

		// userId: actor (join) or target (workspace role).
		List<Map<String, Object>> mine = events(owner, "&userId=" + plain.userId());
		assertThat(mine).extracting(e -> e.get("action")).containsExactlyInAnyOrder("workspace.member-set", "member.join");
		assertThat(events(owner, "&action=workspace.create")).hasSize(2);
		assertThat(events(owner, "&workspaceId=" + bakery)).extracting(e -> e.get("action"))
			.containsExactlyInAnyOrder("workspace.create", "workspace.member-set");
		assertThat(events(owner, "&q=bAkEr")).extracting(e -> e.get("targetLabel")).containsExactly("Bakery");
		assertThat(events(owner, "&from=" + old.minusSeconds(10))).noneMatch(e -> "Old".equals(e.get("actorName")));
		assertThat(events(owner, "&to=" + Instant.now().minus(1, ChronoUnit.DAYS))).isEmpty();

		String all = body("/v1/business/audit", owner);
		int total = JsonPath.read(all, "$.total");
		assertThat(total).isEqualTo(6);
		String first = body("/v1/business/audit?size=2&page=0", owner);
		String second = body("/v1/business/audit?size=2&page=1", owner);
		assertThat((List<?>) JsonPath.read(first, "$.items")).hasSize(2);
		assertThat((Integer) JsonPath.read(second, "$.total")).isEqualTo(total);
		assertThat((String) JsonPath.read(first, "$.items[1].id")).isNotEqualTo(JsonPath.read(second, "$.items[0].id"));
		assertThat((String) JsonPath.read(first, "$.items[0].id")).isEqualTo(JsonPath.read(all, "$.items[0].id"));
		get("/v1/business/audit?size=101", owner).expectStatus().isBadRequest().expectBody()
			.jsonPath("$.errors[0].field").isEqualTo("size");
		get("/v1/business/audit?page=-1", owner).expectStatus().isBadRequest();
	}

	@Test
	void onlyOwnersAndAdminsAndCsvExport() {
		Session owner = ownerOf("business-pro", 10);
		Session admin = member(owner, "ADMIN");
		get("/v1/business/audit", member(owner, null)).expectStatus().isForbidden();
		get("/v1/business/audit", billing(owner)).expectStatus().isForbidden();
		get("/v1/business/audit/export", billing(owner)).expectStatus().isForbidden();
		created("/v1/business/workspaces", admin, Map.of("name", "Shop, \"North\""));

		String csv = get("/v1/business/audit/export", admin).expectStatus().isOk()
			.expectHeader().contentTypeCompatibleWith("text/csv")
			.expectHeader().valueMatches("Content-Disposition", "attachment.*audit\\.csv.*")
			.expectBody(String.class).returnResult().getResponseBody();
		String[] lines = csv.split("\r\n");
		assertThat(lines[0]).isEqualTo("Time,Who,Role,Action,Target,Workspace,Device,IP address");
		int total = JsonPath.read(body("/v1/business/audit", admin), "$.total");
		assertThat(lines).hasSize(total + 1);
		assertThat(lines[1]).matches("\\d{4}-\\d\\d-\\d\\dT[^,]+Z,[^,]*,ADMIN,workspace.create,\"Shop, \"\"North\"\"\",\"Shop, \"\"North\"\"\",Dual App · Android,.+");
		for (int i = 2; i <= 10; i++) {
			get("/v1/business/audit/export?action=member.join", owner).expectStatus().isOk();
		}
		get("/v1/business/audit/export", admin).expectStatus().isEqualTo(429);
	}

}
