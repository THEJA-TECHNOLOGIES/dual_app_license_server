package app.dual.dual_license_server.admin;

import static app.dual.dual_license_server.auth.AuthTestSupport.randomEmail;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;

import app.dual.dual_license_server.business.AuditEvent;

/** Reasons on every write, staff events in the audit log, and who sees them. */
class AdminAuditTests extends AdminTestBase {

	@Test
	void aWriteWithoutAGoodReasonIs400() {
		Signed support = signedIn(StaffRole.SUPPORT);
		AppUser user = appUser(randomEmail());
		post("/admin/v1/users/" + user.userId() + "/disable", support, Map.of()).expectStatus().isBadRequest().expectBody()
			.jsonPath("$.errors[0].field").isEqualTo("reason");
		post("/admin/v1/users/" + user.userId() + "/disable", support, Map.of("reason", "no")).expectStatus().isBadRequest()
			.expectBody().jsonPath("$.errors[0].field").isEqualTo("reason");
		post("/admin/v1/users/" + user.userId() + "/disable", support, Map.of("reason", "x".repeat(501))).expectStatus()
			.isBadRequest();
	}

	@Test
	void staffEventsAreThejaScopedAndNotInTheBusinessConsole() {
		Signed support = signedIn(StaffRole.SUPPORT);
		AppUser owner = businessOwner();
		post("/admin/v1/users/" + owner.userId() + "/enable", support, reason()).expectStatus().isOk();

		AuditEvent event = this.mongo.findOne(Query.query(Criteria.where("actorUserId").is(support.staffId())
			.and("action").is("user.enable")), AuditEvent.class).block();
		assertThat(event.actorType()).isEqualTo(AuditEvent.ActorType.STAFF);
		assertThat(event.scope()).isEqualTo(AuditEvent.Scope.THEJA);
		assertThat(event.actorRole()).isEqualTo("SUPPORT");
		assertThat(event.reason()).isEqualTo("Support ticket 4821");
		assertThat(event.targetId()).isEqualTo(owner.userId());
		assertThat(event.businessId()).isNotNull();

		String console = this.client.get().uri("/v1/business/audit").headers(h -> h.setBearerAuth(owner.access())).exchange()
			.expectStatus().isOk().expectBody(String.class).returnResult().getResponseBody();
		List<String> actions = JsonPath.read(console, "$.items[*].action");
		assertThat(actions).isNotEmpty().doesNotContain("user.enable");
	}

	@Test
	void ownersSeeEverythingAndSupportOnlyTheirOwn() {
		Signed owner = signedIn(StaffRole.OWNER);
		Signed first = signedIn(StaffRole.SUPPORT);
		Signed second = signedIn(StaffRole.SUPPORT);
		AppUser user = appUser(randomEmail());
		post("/admin/v1/users/" + user.userId() + "/enable", first, reason()).expectStatus().isOk();
		post("/admin/v1/users/" + user.userId() + "/sign-out-all", second, reason()).expectStatus().isNoContent();

		String mine = get("/admin/v1/audit-events?size=100", first).expectStatus().isOk().expectBody(String.class).returnResult()
			.getResponseBody();
		List<String> actors = JsonPath.read(mine, "$.items[*].actorUserId");
		assertThat(actors).isNotEmpty().containsOnly(first.staffId());
		get("/admin/v1/audit-events?staffId=" + second.staffId(), first).expectStatus().isOk().expectBody()
			.jsonPath("$.total").isEqualTo(0);

		String all = get("/admin/v1/audit-events?targetId=" + user.userId(), owner).expectStatus().isOk().expectBody(String.class)
			.returnResult().getResponseBody();
		assertThat((List<String>) JsonPath.read(all, "$.items[*].action")).containsExactly("user.sign-out-all", "user.enable");
		assertThat((List<String>) JsonPath.read(all, "$.items[*].scope")).containsOnly("THEJA");
	}

}
