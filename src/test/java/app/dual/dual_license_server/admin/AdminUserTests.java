package app.dual.dual_license_server.admin;

import static app.dual.dual_license_server.auth.AuthTestSupport.randomEmail;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;

import app.dual.dual_license_server.business.AuditEvent;
import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.device.Device;

/** Theja Admin user views and support actions. */
class AdminUserTests extends AdminTestBase {

	String putLinkedAccount(AppUser user, String type, String identifier) {
		String id = UUID.randomUUID().toString();
		this.client.put().uri("/v1/linked-accounts/" + id).headers(h -> h.setBearerAuth(user.access()))
			.bodyValue(Map.of("label", "Work " + type, "type", type, "identifier", identifier, "order", 0, "version", 1))
			.exchange().expectStatus().is2xxSuccessful();
		return id;
	}

	@Test
	void listFiltersAndDetail() {
		String prefix = "adm" + Ids.newId().substring(0, 8).toLowerCase();
		AppUser first = appUser(prefix + "-a@example.com");
		AppUser second = appUser(prefix + "-b@example.com");
		Signed viewer = signedIn(StaffRole.VIEWER);

		String page = get("/admin/v1/users?q=" + prefix, viewer).expectStatus().isOk().expectBody(String.class).returnResult()
			.getResponseBody();
		assertThat((List<String>) JsonPath.read(page, "$.items[*].id")).containsExactly(second.userId(), first.userId());
		assertThat((Integer) JsonPath.read(page, "$.total")).isEqualTo(2);
		assertThat((Integer) JsonPath.read(page, "$.items[0].activeDevices")).isEqualTo(1);
		get("/admin/v1/users?q=" + prefix + "&edition=BUSINESS", viewer).expectStatus().isOk().expectBody().jsonPath("$.total").isEqualTo(0);
		get("/admin/v1/users?q=" + first.userId() + "&status=ACTIVE&plan=free", viewer).expectStatus().isOk().expectBody()
			.jsonPath("$.total").isEqualTo(1);
		get("/admin/v1/users?size=0", viewer).expectStatus().isBadRequest();

		get("/admin/v1/users/" + first.userId(), viewer).expectStatus().isOk().expectBody()
			.jsonPath("$.user.email").isEqualTo(first.email())
			.jsonPath("$.identities[0]").isEqualTo("GOOGLE")
			.jsonPath("$.membership").doesNotExist();
		get("/admin/v1/users/unknown", viewer).expectStatus().isNotFound().expectBody()
			.jsonPath("$.type").isEqualTo("/problems/user-not-found");

		AppUser owner = businessOwner();
		get("/admin/v1/users/" + owner.userId(), viewer).expectStatus().isOk().expectBody()
			.jsonPath("$.membership.businessRole").isEqualTo("OWNER")
			.jsonPath("$.user.businessName").isNotEmpty();
		get("/admin/v1/search?q=" + prefix, viewer).expectStatus().isOk().expectBody()
			.jsonPath("$.users.length()").isEqualTo(2);
		get("/admin/v1/search?q=" + first.deviceId(), viewer).expectStatus().isOk().expectBody()
			.jsonPath("$.devices[0].userEmail").isEqualTo(first.email());
		get("/admin/v1/search?q=a", viewer).expectStatus().isBadRequest();
	}

	@Test
	void identifiersAreMaskedAndARevealIsAuditedWithoutTheValue() {
		AppUser user = appUser(randomEmail());
		String phone = putLinkedAccount(user, "WHATSAPP", "+919876543118");
		putLinkedAccount(user, "INSTAGRAM", "support");
		Signed support = signedIn(StaffRole.SUPPORT);

		String list = get("/admin/v1/users/" + user.userId() + "/linked-accounts", support).expectStatus().isOk()
			.expectBody(String.class).returnResult().getResponseBody();
		assertThat((List<String>) JsonPath.read(list, "$[*].identifierMasked")).containsExactly("+91 ••••• ••118", "su•••••");
		assertThat(list).doesNotContain("9876543118").doesNotContain("support\"");

		post("/admin/v1/linked-accounts/" + phone + "/reveal", support, reason()).expectStatus().isUnauthorized().expectBody()
			.jsonPath("$.type").isEqualTo("/problems/step-up-required");
		post("/admin/v1/linked-accounts/" + phone + "/reveal", support, stepUp(nextCode(support.secret()))).expectStatus().isOk()
			.expectBody().jsonPath("$.identifier").isEqualTo("+919876543118");
		AuditEvent event = this.mongo.findOne(Query.query(Criteria.where("action").is("identifier.reveal").and("targetId").is(phone)),
				AuditEvent.class).block();
		assertThat(event.targetLabel()).isEqualTo("Work WHATSAPP");
		assertThat(event.actorUserId()).isEqualTo(support.staffId());
		assertThat(event.toString()).doesNotContain("9876543118");
	}

	@Test
	void disableRevokesDevicesAndBlocksSignInAndEnableUndoesIt() {
		AppUser user = appUser(randomEmail());
		Signed support = signedIn(StaffRole.SUPPORT);
		post("/admin/v1/users/" + user.userId() + "/disable", support, reason()).expectStatus().isOk().expectBody()
			.jsonPath("$.status").isEqualTo("DISABLED")
			.jsonPath("$.activeDevices").isEqualTo(0);
		this.client.get().uri("/v1/me").headers(h -> h.setBearerAuth(user.access())).exchange().expectStatus().isUnauthorized();
		appSignIn(user.email()).expectStatus().isForbidden().expectBody().jsonPath("$.type").isEqualTo("/problems/account-disabled");

		post("/admin/v1/users/" + user.userId() + "/enable", support, reason()).expectStatus().isOk().expectBody()
			.jsonPath("$.status").isEqualTo("ACTIVE");
		appSignIn(user.email()).expectStatus().isOk();
	}

	@Test
	void aBusinessOwnerCantBeDisabled() {
		AppUser owner = businessOwner();
		Signed support = signedIn(StaffRole.SUPPORT);
		post("/admin/v1/users/" + owner.userId() + "/disable", support, reason()).expectStatus().isEqualTo(409).expectBody()
			.jsonPath("$.type").isEqualTo("/problems/owner-change-not-allowed");
	}

	@Test
	void removeOneDeviceThenItIsGone() {
		AppUser user = appUser(randomEmail());
		Signed support = signedIn(StaffRole.SUPPORT);
		delete("/admin/v1/users/" + user.userId() + "/devices/" + user.deviceId(), support, reason()).expectStatus().isNoContent();
		get("/admin/v1/users/" + user.userId() + "/devices", support).expectStatus().isOk().expectBody()
			.jsonPath("$[0].id").isEqualTo(user.deviceId())
			.jsonPath("$[0].revokedAt").isNotEmpty();
		delete("/admin/v1/users/" + user.userId() + "/devices/" + user.deviceId(), support, reason()).expectStatus().isNotFound()
			.expectBody().jsonPath("$.type").isEqualTo("/problems/device-not-found");
		assertThat(this.mongo.findById(user.deviceId(), Device.class).block().revokedReason()).isEqualTo(Device.RevokedReason.REMOVED);
		assertThat(this.mongo.count(Query.query(Criteria.where("action").is("user.device-remove").and("targetId").is(user.userId())),
				AuditEvent.class).block()).isEqualTo(1);
	}

}
