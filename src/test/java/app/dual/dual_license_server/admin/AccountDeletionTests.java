package app.dual.dual_license_server.admin;

import static app.dual.dual_license_server.auth.AuthTestSupport.randomEmail;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.test.web.reactive.server.WebTestClient;

import app.dual.dual_license_server.business.AuditEvent;
import app.dual.dual_license_server.business.BusinessMember;
import app.dual.dual_license_server.business.BusinessService;
import app.dual.dual_license_server.device.Device;
import app.dual.dual_license_server.linkedaccount.LinkedAccount;
import app.dual.dual_license_server.user.Identity;
import app.dual.dual_license_server.user.User;

/** Account deletion by the user (emailed code) and by Theja Admin. */
class AccountDeletionTests extends AdminTestBase {

	WebTestClient.ResponseSpec start(AppUser user) {
		return this.client.post().uri("/v1/me/deletion/start").header("X-Forwarded-For", "203.0.113.9")
			.headers(h -> h.setBearerAuth(user.access())).exchange();
	}

	WebTestClient.ResponseSpec confirm(AppUser user, String code) {
		return this.client.post().uri("/v1/me/deletion/confirm").headers(h -> h.setBearerAuth(user.access()))
			.bodyValue(Map.of("code", code)).exchange();
	}

	/** Asks for a deletion code and returns it. */
	String code(AppUser user) {
		start(user).expectStatus().isAccepted();
		return sender().lastCode(user.email());
	}

	void putPersonalAccount(AppUser user) {
		this.client.put().uri("/v1/linked-accounts/" + UUID.randomUUID()).headers(h -> h.setBearerAuth(user.access()))
			.bodyValue(Map.of("label", "Work", "type", "WHATSAPP", "identifier", "+919812345678", "order", 0, "version", 1))
			.exchange().expectStatus().is2xxSuccessful();
	}

	AppUser member(AppUser owner, String role) {
		String email = randomEmail();
		Map<String, Object> body = new HashMap<>();
		body.put("emails", List.of(email));
		body.put("businessRole", role);
		this.client.post().uri("/v1/business/invites").headers(h -> h.setBearerAuth(owner.access())).bodyValue(body).exchange()
			.expectStatus().isOk();
		return appUser(email);
	}

	@Test
	void personalUserDeletesWithTheEmailedCode() {
		AppUser user = appUser(randomEmail());
		putPersonalAccount(user);
		String code = code(user);
		confirm(user, code.equals("000000") ? "111111" : "000000").expectStatus().isUnauthorized().expectBody()
			.jsonPath("$.type").isEqualTo("/problems/invalid-code");
		// A sign-in code never confirms a deletion.
		confirm(user, code).expectStatus().isNoContent();

		User tombstone = this.mongo.findById(user.userId(), User.class).block();
		assertThat(tombstone.status()).isEqualTo(User.Status.DELETED);
		assertThat(tombstone.deletedAt()).isNotNull();
		assertThat(tombstone.email()).isNull();
		assertThat(tombstone.displayName()).isNull();
		assertThat(tombstone.createdAt()).isNotNull();
		assertThat(tombstone.planCode()).isEqualTo("free");
		Query byUser = Query.query(Criteria.where("userId").is(user.userId()));
		assertThat(this.mongo.count(byUser, LinkedAccount.class).block()).isZero();
		assertThat(this.mongo.count(byUser, Identity.class).block()).isZero();
		assertThat(this.mongo.find(byUser, Device.class).collectList().block()).allSatisfy(d -> assertThat(d.revokedAt()).isNotNull());

		this.client.get().uri("/v1/me").headers(h -> h.setBearerAuth(user.access())).exchange().expectStatus().isUnauthorized();
		appSignIn(user.email()).expectStatus().isNotFound();
		AppUser again = appUser(user.email());
		assertThat(again.userId()).isNotEqualTo(user.userId());
		eventuallyTrue(() -> sender().accountDeletedCount(user.email()) == 1);
	}

	@Test
	void ownerIsRefusedAndMemberLeavesTheBusinessFirst() {
		AppUser owner = businessOwner();
		start(owner).expectStatus().isEqualTo(409).expectBody().jsonPath("$.type").isEqualTo("/problems/owner-must-transfer");

		AppUser admin = member(owner, "ADMIN");
		String businessId = this.mongo.findById(owner.userId(), User.class).block().businessId();
		String workspace = JsonPath.read(this.client.post().uri("/v1/business/workspaces").headers(h -> h.setBearerAuth(owner.access()))
			.bodyValue(Map.of("name", "Client A")).exchange().expectStatus().isCreated().expectBody(String.class).returnResult()
			.getResponseBody(), "$.id");
		this.client.post().uri("/v1/business/workspaces/" + workspace + "/linked-accounts").headers(h -> h.setBearerAuth(admin.access()))
			.bodyValue(Map.of("label", "Sales", "type", "WHATSAPP", "identifier", "+919811111111")).exchange().expectStatus().isCreated();

		confirm(admin, code(admin)).expectStatus().isNoContent();
		assertThat(this.mongo.count(Query.query(Criteria.where("userId").is(admin.userId())), BusinessMember.class).block()).isZero();
		assertThat(this.mongo.count(Query.query(Criteria.where("businessId").is(businessId)), BusinessMember.class).block()).isEqualTo(1);
		assertThat(this.mongo.count(Query.query(Criteria.where("workspaceId").is(workspace).and("deletedAt").isNull()), LinkedAccount.class)
			.block()).isEqualTo(1);
		assertThat(this.mongo.findById(admin.userId(), User.class).block().status()).isEqualTo(User.Status.DELETED);
	}

	@Test
	void adminDeleteNeedsOwnerAndStepUp() {
		AppUser user = appUser(randomEmail());
		Signed support = signedIn(StaffRole.SUPPORT);
		delete("/admin/v1/users/" + user.userId(), support, stepUp(nextCode(support.secret()))).expectStatus().isForbidden();
		Signed owner = signedIn(StaffRole.OWNER);
		delete("/admin/v1/users/" + user.userId(), owner, stepUp("000000")).expectStatus().isUnauthorized().expectBody()
			.jsonPath("$.type").isEqualTo("/problems/step-up-required");
		delete("/admin/v1/users/" + user.userId(), owner, stepUp(nextCode(owner.secret()))).expectStatus().isNoContent();
		assertThat(this.mongo.findById(user.userId(), User.class).block().status()).isEqualTo(User.Status.DELETED);
		AuditEvent event = this.mongo.findOne(Query.query(Criteria.where("targetId").is(user.userId()).and("action").is("user.delete")),
				AuditEvent.class).block();
		assertThat(event.targetLabel()).isEqualTo(BusinessService.mask(user.email()));
		delete("/admin/v1/users/" + user.userId(), owner, stepUp(nextCode(owner.secret()))).expectStatus().isNotFound();
		eventuallyTrue(() -> sender().accountDeletedCount(user.email()) == 1);

		AppUser businessOwner = businessOwner();
		delete("/admin/v1/users/" + businessOwner.userId(), owner, stepUp(nextCode(owner.secret()))).expectStatus().isEqualTo(409);
	}

	@Test
	void adminResetsConsoleTwoStep() {
		AppUser user = appUser(randomEmail());
		User current = this.mongo.findById(user.userId(), User.class).block();
		this.mongo.save(current.withConsoleTotpSecretEnc("x").withConsoleTotpEnabled(true).withConsoleTotpLastStep(5L)).block();
		String uri = "/admin/v1/users/" + user.userId() + "/console-2fa/reset";
		post(uri, signedIn(StaffRole.VIEWER), reason()).expectStatus().isForbidden();
		post(uri, signedIn(StaffRole.SUPPORT), reason()).expectStatus().isNoContent();
		User reset = this.mongo.findById(user.userId(), User.class).block();
		assertThat(reset.consoleTotpEnabled()).isNull();
		assertThat(reset.consoleTotpSecretEnc()).isNull();
		assertThat(this.mongo.exists(Query.query(Criteria.where("targetId").is(user.userId()).and("action").is("user.console-2fa-reset")),
				AuditEvent.class).block()).isTrue();
	}

	/** Emails go out after the request; poll briefly (test code only). */
	static void eventuallyTrue(java.util.function.BooleanSupplier condition) {
		long deadline = System.nanoTime() + 5_000_000_000L;
		while (!condition.getAsBoolean()) {
			assertThat(System.nanoTime()).as("condition not met within 5s").isLessThan(deadline);
			try {
				Thread.sleep(50);
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				throw new IllegalStateException(ex);
			}
		}
	}

}
