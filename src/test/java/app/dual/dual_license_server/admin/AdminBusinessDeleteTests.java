package app.dual.dual_license_server.admin;

import static app.dual.dual_license_server.auth.AuthTestSupport.randomEmail;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.business.AuditEvent;
import app.dual.dual_license_server.business.Business;
import app.dual.dual_license_server.business.BusinessInvite;
import app.dual.dual_license_server.business.BusinessMember;
import app.dual.dual_license_server.business.Workspace;
import app.dual.dual_license_server.business.WorkspaceMember;
import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.device.Device;
import app.dual.dual_license_server.device.DeviceService;
import app.dual.dual_license_server.linkedaccount.LinkedAccount;
import app.dual.dual_license_server.linkedaccount.LinkedAccountDevice;
import app.dual.dual_license_server.user.User;

/** Theja Admin deleting a Business: the tombstone, what is removed, and who may do it. */
class AdminBusinessDeleteTests extends AdminTestBase {

	/** Real behaviour unless a test stubs it (the re-run test makes one wipe fail). */
	@MockitoSpyBean
	DeviceService devices;

	/** A Business with its Owner, one joined member, one pending invite, a workspace and a linked account. */
	record Seeded(String businessId, String name, AppUser owner, AppUser member, String workspaceId, String linkedAccountId) {
	}

	Seeded seeded() {
		AppUser owner = businessOwner();
		Business business = businessOf(owner.userId());
		String memberEmail = randomEmail();
		this.client.post().uri("/v1/business/invites").headers(h -> h.setBearerAuth(owner.access()))
			.bodyValue(Map.of("emails", List.of(memberEmail, randomEmail())))
			.exchange().expectStatus().is2xxSuccessful();
		AppUser member = appUser(memberEmail, sender().lastInviteToken(memberEmail));
		String created = this.client.post().uri("/v1/business/workspaces").headers(h -> h.setBearerAuth(owner.access()))
			.bodyValue(Map.of("name", "Client A")).exchange().expectStatus().isCreated().expectBody(String.class).returnResult()
			.getResponseBody();
		String workspaceId = JsonPath.read(created, "$.id");
		this.mongo.insert(new WorkspaceMember(Ids.newId(), workspaceId, business.id(), member.userId(),
				app.dual.dual_license_server.business.WorkspaceRole.MEMBER, owner.userId(), Instant.now())).block();
		String accountId = Ids.newId();
		this.mongo.insert(new LinkedAccount(accountId, null, "Shop", LinkedAccount.Type.WHATSAPP, null, null, null, 0, 1,
				Instant.now(), Instant.now(), null, business.id(), workspaceId, owner.userId(), "h-" + accountId)).block();
		this.mongo.insert(new LinkedAccountDevice(Ids.newId(), accountId, workspaceId, business.id(), member.userId(),
				member.deviceId(), Instant.now())).block();
		this.mongo.save(this.mongo.findById(business.id(), Business.class).block()
			.withContactPhoneEnc(this.cipher.encrypt("+919876543210"))
			.withLogoUrl("https://cdn.example.com/acme.png")
			.withPolicy(new Business.Policy(true, null, 2))).block();
		return new Seeded(business.id(), business.name(), owner, member, workspaceId, accountId);
	}

	Business businessOf(String userId) {
		String businessId = this.mongo.findOne(Query.query(Criteria.where("userId").is(userId)), BusinessMember.class).block()
			.businessId();
		return this.mongo.findById(businessId, Business.class).block();
	}

	static Map<String, Object> deleteBody(String code, String confirmName) {
		Map<String, Object> body = new HashMap<>(stepUp(code));
		body.put("confirmName", confirmName);
		return body;
	}

	long count(Class<?> type, String businessId) {
		return this.mongo.count(Query.query(Criteria.where("businessId").is(businessId)), type).block();
	}

	/** The end state of a deleted Business, used here and by the re-run test. */
	void assertDeleted(Seeded b) {
		Business stored = this.mongo.findById(b.businessId(), Business.class).block();
		assertThat(stored.status()).isEqualTo(Business.Status.DELETED);
		assertThat(stored.deletedAt()).isNotNull();
		assertThat(stored.name()).isEqualTo(b.name());
		assertThat(stored.planCode()).isEqualTo("business-pro");
		assertThat(stored.contactPhoneEnc()).isNull();
		assertThat(stored.logoUrl()).isNull();
		assertThat(stored.policy()).isNull();
		assertThat(count(BusinessMember.class, b.businessId())).isZero();
		assertThat(count(BusinessInvite.class, b.businessId())).isZero();
		assertThat(count(Workspace.class, b.businessId())).isZero();
		assertThat(count(WorkspaceMember.class, b.businessId())).isZero();
		assertThat(count(LinkedAccountDevice.class, b.businessId())).isZero();
		assertThat(this.mongo.findById(b.linkedAccountId(), LinkedAccount.class).block().deletedAt()).isNotNull();
		for (AppUser user : List.of(b.owner(), b.member())) {
			User u = this.mongo.findById(user.userId(), User.class).block();
			assertThat(u.status()).isEqualTo(User.Status.DISABLED);
			assertThat(u.businessId()).isNull();
			Device device = this.mongo.findById(user.deviceId(), Device.class).block();
			assertThat(device.revokedAt()).isNotNull();
			assertThat(device.wipeRequestedAt()).isNotNull();
		}
		assertThat(this.mongo.find(Query.query(Criteria.where("businessId").is(b.businessId()).and("action").is("business.delete")),
				AuditEvent.class).collectList().block()).singleElement()
			.satisfies(event -> assertThat(event.targetLabel()).isEqualTo(b.name()));
	}

	@Test
	void anOwnerDeletesABusinessAndKeepsATombstone() {
		Seeded b = seeded();
		Signed owner = signedIn(StaffRole.OWNER);
		String path = "/admin/v1/businesses/" + b.businessId();
		delete(path, owner, deleteBody(nextCode(owner.secret()), b.name())).expectStatus().isNoContent();
		assertDeleted(b);
		// Former members get today's removed-member answer; their tokens no longer work.
		appSignIn(b.member().email()).expectStatus().isForbidden();
		this.client.get().uri("/v1/me").headers(h -> h.setBearerAuth(b.member().access())).exchange().expectStatus()
			.isUnauthorized();
		// Readable, never changed again.
		get(path, owner).expectStatus().isOk().expectBody().jsonPath("$.status").isEqualTo("DELETED")
			.jsonPath("$.deletedAt").isNotEmpty();
		delete(path, owner, deleteBody(nextCode(owner.secret()), b.name())).expectStatus().isNotFound();
		post(path + "/suspend", owner, reason()).expectStatus().isNotFound();
		Signed finance = signedIn(StaffRole.FINANCE);
		put(path + "/plan", finance, Map.of("planCode", "business-plus", "seats", 10, "reason", "Support ticket 4821"))
			.expectStatus().isNotFound();
		get(path + "/audit", owner).expectStatus().isOk();
	}

	@Test
	void aDeleteThatFailsPartWayFinishesWhenRunAgain() {
		Seeded b = seeded();
		Signed owner = signedIn(StaffRole.OWNER);
		String path = "/admin/v1/businesses/" + b.businessId();
		// The member's device wipe fails once, as a dropped connection would.
		doReturn(Mono.error(new IllegalStateException("connection lost"))).doCallRealMethod()
			.when(this.devices).wipeAppDevices(eq(b.member().userId()));
		delete(path, owner, deleteBody(nextCode(owner.secret()), b.name())).expectStatus().is5xxServerError();
		// Stopped part-way: not DELETED, invites already gone, the member still listed so a retry finds them.
		assertThat(this.mongo.findById(b.businessId(), Business.class).block().status()).isNotEqualTo(Business.Status.DELETED);
		assertThat(count(BusinessInvite.class, b.businessId())).isZero();
		assertThat(this.mongo.findOne(Query.query(Criteria.where("userId").is(b.member().userId())), BusinessMember.class).block())
			.isNotNull();
		delete(path, owner, deleteBody(nextCode(owner.secret()), b.name())).expectStatus().isNoContent();
		assertDeleted(b);
	}

	@Test
	void deletingNeedsTheOwnerRoleStepUpAndTheName() {
		Seeded b = seeded();
		String path = "/admin/v1/businesses/" + b.businessId();
		Signed support = signedIn(StaffRole.SUPPORT);
		delete(path, support, deleteBody(nextCode(support.secret()), b.name())).expectStatus().isForbidden();
		Signed owner = signedIn(StaffRole.OWNER);
		delete(path, owner, deleteBody(nextCode(owner.secret()), b.name() + " typo")).expectStatus().isBadRequest().expectBody()
			.jsonPath("$.errors[0].field").isEqualTo("confirmName");
		delete(path, owner, deleteBody("000000", b.name())).expectStatus().isUnauthorized();
		delete("/admin/v1/businesses/no-such-id", owner, deleteBody(nextCode(owner.secret()), b.name())).expectStatus()
			.isNotFound();
		assertThat(this.mongo.findById(b.businessId(), Business.class).block().status()).isEqualTo(Business.Status.ACTIVE);
		assertThat(count(BusinessMember.class, b.businessId())).isEqualTo(2);
	}

	@Test
	@SuppressWarnings("unchecked")
	void theListShowsDeletionRequestsAndTheDetailTheirReason() {
		Seeded b = seeded();
		Seeded other = seeded();
		this.client.post().uri("/v1/business/deletion-request/code").headers(h -> h.setBearerAuth(b.owner().access()))
			.exchange().expectStatus().isAccepted();
		this.client.post().uri("/v1/business/deletion-request").headers(h -> h.setBearerAuth(b.owner().access()))
			.bodyValue(Map.of("reason", "We are closing the company", "code", sender().businessDeletionCode(b.owner().email()))).exchange().expectStatus().isNoContent();
		Signed viewer = signedIn(StaffRole.VIEWER);
		String page = get("/admin/v1/businesses?deletionRequested=true&size=100", viewer).expectStatus().isOk()
			.expectBody(String.class).returnResult().getResponseBody();
		List<String> ids = JsonPath.read(page, "$.items[*].id");
		assertThat(ids).contains(b.businessId()).doesNotContain(other.businessId());
		assertThat((List<Object>) JsonPath.read(page, "$.items[?(@.id == '" + b.businessId() + "')].deletionRequestedAt"))
			.doesNotContainNull();
		get("/admin/v1/businesses/" + b.businessId(), viewer).expectStatus().isOk().expectBody()
			.jsonPath("$.deletionRequestReason").isEqualTo("We are closing the company")
			.jsonPath("$.deletedAt").doesNotExist();
	}

}
