package app.dual.dual_license_server.admin;

import static app.dual.dual_license_server.auth.AuthTestSupport.device;
import static app.dual.dual_license_server.auth.AuthTestSupport.randomEmail;
import static app.dual.dual_license_server.auth.AuthTestSupport.randomIp;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.jayway.jsonpath.JsonPath;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.test.web.reactive.server.WebTestClient;

import app.dual.dual_license_server.billing.PlanCatalog;
import app.dual.dual_license_server.business.AuditEvent;
import app.dual.dual_license_server.business.Business;
import app.dual.dual_license_server.business.BusinessInvite;
import app.dual.dual_license_server.business.BusinessMember;
import app.dual.dual_license_server.business.BusinessService;
import app.dual.dual_license_server.common.Hashes;
import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.user.User;

/** Theja Admin Businesses: list, onboarding, detail, profile, members, workspaces, audit, plan, limits, status and Owner. */
class AdminBusinessTests extends AdminTestBase {

	@Autowired
	PlanCatalog catalog;

	record Onboarded(String businessId, String ownerEmail, String name) {
	}

	Onboarded onboard(Signed staff) {
		String email = randomEmail();
		String name = "Biz " + Ids.newId().substring(24);
		String body = post("/admin/v1/businesses", staff, onboardBody(name, email)).expectStatus().isCreated()
			.expectBody(String.class).returnResult().getResponseBody();
		return new Onboarded(JsonPath.read(body, "$.businessId"), email, name);
	}

	static Map<String, Object> onboardBody(String name, String ownerEmail) {
		Map<String, Object> body = new HashMap<>();
		body.put("name", name);
		body.put("ownerEmail", ownerEmail);
		body.put("ownerName", "Owner Name");
		body.put("reason", "Signed order form 118");
		return body;
	}

	/** The Owner invites {@code email} with {@code role} (null: plain member); they sign up and join. */
	AppUser member(AppUser owner, String role) {
		String email = randomEmail();
		Map<String, Object> body = new HashMap<>();
		body.put("emails", List.of(email));
		body.put("businessRole", role);
		this.client.post().uri("/v1/business/invites").headers(h -> h.setBearerAuth(owner.access())).bodyValue(body).exchange()
			.expectStatus().isOk();
		return appUser(email);
	}

	List<AuditEvent> events(String businessId, String action) {
		return this.mongo.find(Query.query(Criteria.where("businessId").is(businessId).and("action").is(action)), AuditEvent.class)
			.collectList()
			.block();
	}

	WebTestClient.ResponseSpec reasoned(String uri, Signed s) {
		return post(uri, s, reason());
	}

	@Test
	void onboardingNeverReturnsTheTokenAndIsAudited() {
		Signed support = signedIn(StaffRole.SUPPORT);
		Onboarded b = onboard(support);
		String raw = get("/admin/v1/businesses/" + b.businessId(), support).expectStatus().isOk().expectBody(String.class)
			.returnResult().getResponseBody();
		assertThat((Boolean) JsonPath.read(raw, "$.owner.joined")).isFalse();
		assertThat((String) JsonPath.read(raw, "$.owner.inviteEmailMasked")).contains("***@");
		assertThat(raw).doesNotContain("billingEmail", "contactName", "contactPhone");

		String created = post("/admin/v1/businesses", support, onboardBody("Other", randomEmail()))
			.expectStatus().isCreated().expectBody(String.class).returnResult().getResponseBody();
		assertThat(created).doesNotContain("inviteToken").contains("inviteExpiresAt");
		assertThat(events(b.businessId(), "business.onboard")).singleElement().satisfies(e -> {
			assertThat(e.actorType()).isEqualTo(AuditEvent.ActorType.STAFF);
			assertThat(e.reason()).isEqualTo("Signed order form 118");
		});
		// The Owner still got the invite by email.
		assertThat(sender().lastInviteToken(b.ownerEmail())).isNotBlank();
	}

	@Test
	void onboardingRefusesPersonalAndUsedEmailsAndWrongRoles() {
		Signed support = signedIn(StaffRole.SUPPORT);
		AppUser personal = appUser(randomEmail());
		post("/admin/v1/businesses", support, onboardBody("P", personal.email())).expectStatus().isEqualTo(409)
			.expectBody().jsonPath("$.type").isEqualTo("/problems/email-is-personal");
		AppUser owner = businessOwner();
		post("/admin/v1/businesses", support, onboardBody("B", owner.email())).expectStatus().isEqualTo(409)
			.expectBody().jsonPath("$.type").isEqualTo("/problems/email-in-use");
		post("/admin/v1/businesses", signedIn(StaffRole.FINANCE), onboardBody("F", randomEmail()))
			.expectStatus().isForbidden();
		Map<String, Object> noReason = onboardBody("R", randomEmail());
		noReason.remove("reason");
		post("/admin/v1/businesses", support, noReason).expectStatus().isBadRequest();
	}

	@Test
	void listFilters() {
		Signed owner = signedIn(StaffRole.OWNER);
		Onboarded a = onboard(owner);
		put("/admin/v1/businesses/" + a.businessId() + "/plan", owner,
				Map.of("planCode", "business-pro", "seats", 3, "reason", "Paid by bank transfer")).expectStatus().isOk();
		Signed viewer = signedIn(StaffRole.VIEWER);
		get("/admin/v1/businesses?q=" + a.name(), viewer).expectStatus().isOk().expectBody()
			.jsonPath("$.total").isEqualTo(1)
			.jsonPath("$.items[0].id").isEqualTo(a.businessId())
			.jsonPath("$.items[0].planCode").isEqualTo("business-pro")
			.jsonPath("$.items[0].ownerJoined").isEqualTo(false)
			.jsonPath("$.items[0].seats.total").isEqualTo(3)
			.jsonPath("$.items[0].workspaces").isEqualTo(0);
		get("/admin/v1/businesses?q=" + a.businessId() + "&plan=business-free", viewer).expectStatus().isOk().expectBody()
			.jsonPath("$.total").isEqualTo(0);
		get("/admin/v1/businesses?q=" + a.businessId() + "&status=ACTIVE", viewer).expectStatus().isOk().expectBody()
			.jsonPath("$.total").isEqualTo(1);
		get("/admin/v1/businesses?size=101", viewer).expectStatus().isBadRequest();
		get("/admin/v1/businesses/unknown", viewer).expectStatus().isNotFound().expectBody()
			.jsonPath("$.type").isEqualTo("/problems/business-not-found");
	}

	@Test
	void profileEditIsAuditedWithBeforeAndAfter() {
		Signed support = signedIn(StaffRole.SUPPORT);
		Onboarded b = onboard(support);
		Map<String, Object> body = new HashMap<>(reason());
		body.put("name", "Renamed Co");
		body.put("industry", "Retail");
		// Fields that no longer exist are ignored.
		body.put("billingEmail", "not an email");
		body.put("contactName", "Asha Rao");
		body.put("contactPhone", "+14155550123");
		patch("/admin/v1/businesses/" + b.businessId(), support, body).expectStatus().isOk().expectBody()
			.jsonPath("$.name").isEqualTo("Renamed Co")
			.jsonPath("$.industry").isEqualTo("Retail");
		AuditEvent event = events(b.businessId(), "business.update").getFirst();
		assertThat(event.details()).containsEntry("fields", List.of("name", "industry"));
		assertThat(event.details().get("before").toString()).contains(b.name());
		assertThat(event.details().get("after")).isEqualTo(Map.of("name", "Renamed Co", "industry", "Retail"));
		assertThat(event.details().toString()).doesNotContain("4155550123");
		patch("/admin/v1/businesses/" + b.businessId(), signedIn(StaffRole.VIEWER), body).expectStatus().isForbidden();
	}

	@Test
	void countryCodeSetsTheCountryAndIsAudited() {
		Signed support = signedIn(StaffRole.SUPPORT);
		Map<String, Object> onboard = onboardBody("Country Co", randomEmail());
		onboard.put("countryCode", "in");
		onboard.put("contactPhone", "+919876543118"); // no longer a field: ignored
		String id = JsonPath.read(post("/admin/v1/businesses", support, onboard).expectStatus().isCreated().expectBody(String.class)
			.returnResult().getResponseBody(), "$.businessId");
		get("/admin/v1/businesses/" + id, support).expectStatus().isOk().expectBody()
			.jsonPath("$.country").isEqualTo("India")
			.jsonPath("$.countryCode").isEqualTo("IN");
		Map<String, Object> body = new HashMap<>(reason());
		body.put("countryCode", "DE");
		patch("/admin/v1/businesses/" + id, support, body).expectStatus().isOk().expectBody()
			.jsonPath("$.country").isEqualTo("Germany")
			.jsonPath("$.countryCode").isEqualTo("DE");
		AuditEvent event = events(id, "business.update").getFirst();
		assertThat(event.details().get("before")).isEqualTo(Map.of("country", "India", "countryCode", "IN"));
		assertThat(event.details().get("after")).isEqualTo(Map.of("country", "Germany", "countryCode", "DE"));
		onboard.put("countryCode", "ZZ");
		post("/admin/v1/businesses", support, onboard).expectStatus().isBadRequest().expectBody()
			.jsonPath("$.errors[0].field").isEqualTo("countryCode");
	}

	@Test
	void membersWorkspacesAndAudit() {
		AppUser owner = businessOwner();
		String businessId = this.mongo.findOne(Query.query(Criteria.where("userId").is(owner.userId())), BusinessMember.class)
			.block()
			.businessId();
		String workspace = JsonPath.read(this.client.post().uri("/v1/business/workspaces").headers(h -> h.setBearerAuth(owner.access()))
			.bodyValue(Map.of("name", "Client A")).exchange().expectStatus().isCreated().expectBody(String.class).returnResult()
			.getResponseBody(), "$.id");
		this.client.post().uri("/v1/business/workspaces/" + workspace + "/linked-accounts").headers(h -> h.setBearerAuth(owner.access()))
			.bodyValue(Map.of("label", "Sales", "type", "WHATSAPP", "identifier", "+919812345678")).exchange()
			.expectStatus().isCreated();

		Signed support = signedIn(StaffRole.SUPPORT);
		get("/admin/v1/businesses/" + businessId + "/members", signedIn(StaffRole.VIEWER)).expectStatus().isOk().expectBody()
			.jsonPath("$.members[0].userId").isEqualTo(owner.userId())
			.jsonPath("$.members[0].workspaceRoles").isArray();
		String supportView = get("/admin/v1/businesses/" + businessId + "/workspaces", support).expectStatus().isOk()
			.expectBody(String.class).returnResult().getResponseBody();
		assertThat((String) JsonPath.read(supportView, "$[0].linkedAccounts[0].identifierMasked")).isEqualTo("+91 ••••• ••678");
		assertThat(supportView).doesNotContain("9812345678");
		get("/admin/v1/businesses/" + businessId + "/workspaces", signedIn(StaffRole.FINANCE)).expectStatus().isOk().expectBody()
			.jsonPath("$[0].linkedAccountCount").isEqualTo(1)
			.jsonPath("$[0].linkedAccounts").doesNotExist();

		reasoned("/admin/v1/businesses/" + businessId + "/suspend", support).expectStatus().isOk();
		String audit = get("/admin/v1/businesses/" + businessId + "/audit", signedIn(StaffRole.FINANCE)).expectStatus().isOk()
			.expectBody(String.class).returnResult().getResponseBody();
		assertThat((List<String>) JsonPath.read(audit, "$.items[*].scope")).contains("THEJA", "BUSINESS");
		assertThat((String) JsonPath.read(audit, "$.items[0].action")).isEqualTo("business.suspend");
		get("/admin/v1/businesses/" + businessId + "/audit", signedIn(StaffRole.VIEWER)).expectStatus().isForbidden();
	}

	@Test
	void planChangeMovesMembersAndChecksSeats() {
		AppUser owner = businessOwner();
		AppUser plain = member(owner, null);
		String businessId = this.mongo.findById(owner.userId(), User.class).block().businessId();

		Signed finance = signedIn(StaffRole.FINANCE);
		put("/admin/v1/businesses/" + businessId + "/plan", signedIn(StaffRole.SUPPORT),
				Map.of("planCode", "business-plus", "seats", 5, "reason", "Downgrade ticket 77")).expectStatus().isForbidden();
		put("/admin/v1/businesses/" + businessId + "/plan", finance,
				Map.of("planCode", "business-plus", "seats", 1, "reason", "Downgrade ticket 77")).expectStatus().isBadRequest()
			.expectBody().jsonPath("$.errors[0].field").isEqualTo("seats")
			.jsonPath("$.errors[0].message").isEqualTo("must be at least 2");
		put("/admin/v1/businesses/" + businessId + "/plan", finance,
				Map.of("planCode", "business-free", "seats", 1, "reason", "Downgrade ticket 77")).expectStatus().isEqualTo(409)
			.expectBody().jsonPath("$.type").isEqualTo("/problems/not-enough-seats").jsonPath("$.inUse").isEqualTo(2);
		put("/admin/v1/businesses/" + businessId + "/plan", finance, Map.of("planCode", "pro", "seats", 5, "reason", "Wrong plan code"))
			.expectStatus().isBadRequest();

		BusinessMember before = this.mongo.findOne(Query.query(Criteria.where("userId").is(plain.userId())), BusinessMember.class).block();
		put("/admin/v1/businesses/" + businessId + "/plan", finance,
				Map.of("planCode", "business-plus", "seats", 2, "reason", "Downgrade ticket 77")).expectStatus().isOk().expectBody()
			.jsonPath("$.planCode").isEqualTo("business-plus")
			.jsonPath("$.seats.total").isEqualTo(2);
		assertThat(this.mongo.findById(plain.userId(), User.class).block().planCode()).isEqualTo("business-plus");
		assertThat(this.mongo.findById(owner.userId(), User.class).block().planCode()).isEqualTo("business-plus");
		BusinessMember after = this.mongo.findOne(Query.query(Criteria.where("userId").is(plain.userId())), BusinessMember.class).block();
		assertThat(after.accessChangedAt()).isEqualTo(before.accessChangedAt());
		this.client.post().uri("/v1/licenses").headers(h -> h.setBearerAuth(plain.access())).exchange().expectStatus().isOk().expectBody()
			.jsonPath("$.plan").isEqualTo("business-plus");
		AuditEvent event = events(businessId, "business.plan-change").getFirst();
		assertThat(event.details().get("before")).isEqualTo(Map.of("planCode", "business-pro", "seats", 5));
		assertThat(event.details().get("after")).isEqualTo(Map.of("planCode", "business-plus", "seats", 2));
	}

	@Test
	void suspendAndResume() {
		AppUser owner = businessOwner();
		String businessId = this.mongo.findById(owner.userId(), User.class).block().businessId();
		Signed support = signedIn(StaffRole.SUPPORT);
		reasoned("/admin/v1/businesses/" + businessId + "/suspend", support).expectStatus().isOk().expectBody()
			.jsonPath("$.status").isEqualTo("SUSPENDED")
			.jsonPath("$.suspendedReason").isNotEmpty();
		appSignIn(owner.email()).expectStatus().isForbidden();
		reasoned("/admin/v1/businesses/" + businessId + "/resume", support).expectStatus().isOk().expectBody()
			.jsonPath("$.status").isEqualTo("ACTIVE");
		appSignIn(owner.email()).expectStatus().isOk();
		assertThat(events(businessId, "business.suspend")).hasSize(1);
		assertThat(events(businessId, "business.resume")).hasSize(1);
		reasoned("/admin/v1/businesses/" + businessId + "/suspend", signedIn(StaffRole.FINANCE)).expectStatus().isForbidden();
	}

	@Test
	void transferOwnerFollowsTheConsoleRules() {
		AppUser owner = businessOwner();
		AppUser admin = member(owner, "ADMIN");
		AppUser plain = member(owner, null);
		String businessId = this.mongo.findById(owner.userId(), User.class).block().businessId();
		Signed support = signedIn(StaffRole.SUPPORT);
		post("/admin/v1/businesses/" + businessId + "/transfer-owner", support, Map.of("userId", plain.userId(), "reason", "Owner left co."))
			.expectStatus().isEqualTo(409).expectBody().jsonPath("$.type").isEqualTo("/problems/invalid-transfer-target");
		post("/admin/v1/businesses/" + businessId + "/transfer-owner", support, Map.of("userId", admin.userId(), "reason", "Owner left co."))
			.expectStatus().isOk().expectBody()
			.jsonPath("$.owner.userId").isEqualTo(admin.userId());
		assertThat(this.mongo.findOne(Query.query(Criteria.where("userId").is(owner.userId())), BusinessMember.class).block()
			.businessRole().name()).isEqualTo("ADMIN");
		assertThat(events(businessId, "owner.transfer")).singleElement()
			.satisfies(e -> assertThat(e.actorType()).isEqualTo(AuditEvent.ActorType.STAFF));
	}

	@Test
	void ownerInviteIsResentOnlyBeforeTheOwnerJoins() {
		Signed support = signedIn(StaffRole.SUPPORT);
		Onboarded b = onboard(support);
		String first = sender().lastInviteToken(b.ownerEmail());
		reasoned("/admin/v1/businesses/" + b.businessId() + "/resend-owner-invite", support).expectStatus().isOk().expectBody()
			.jsonPath("$.inviteExpiresAt").isNotEmpty()
			.jsonPath("$.inviteToken").doesNotExist();
		String second = sender().lastInviteToken(b.ownerEmail());
		assertThat(second).isNotEqualTo(first);
		assertThat(events(b.businessId(), "owner.invite-resend")).hasSize(1);

		appUser(b.ownerEmail(), second);
		reasoned("/admin/v1/businesses/" + b.businessId() + "/resend-owner-invite", support).expectStatus().isEqualTo(409)
			.expectBody().jsonPath("$.type").isEqualTo("/problems/owner-already-joined");
	}

	@Test
	void resendRecoversAGoneInviteOrAWrongEmail() {
		Signed support = signedIn(StaffRole.SUPPORT);
		Onboarded b = onboard(support);
		String path = "/admin/v1/businesses/" + b.businessId() + "/resend-owner-invite";

		// A mistyped email: a new invite replaces the pending one, whose link stops working.
		String oldToken = sender().lastInviteToken(b.ownerEmail());
		String fixed = randomEmail();
		post(path, support, Map.of("ownerEmail", fixed, "ownerName", "Right Owner", "reason", "Typo in the email")).expectStatus().isOk();
		assertThat(this.mongo.count(Query.query(Criteria.where("businessId").is(b.businessId())), BusinessInvite.class).block())
			.isEqualTo(1);
		assertThat(this.mongo.findOne(Query.query(Criteria.where("tokenHash").is(Hashes.sha256(oldToken))), BusinessInvite.class)
			.blockOptional()).isEmpty();
		AuditEvent event = events(b.businessId(), "owner.invite-resend").getFirst();
		assertThat(event.details()).containsEntry("oldEmail", BusinessService.mask(b.ownerEmail()))
			.containsEntry("newEmail", BusinessService.mask(fixed));
		assertThat(event.details().toString()).doesNotContain(fixed);

		// The invite is gone (as after the TTL): an email is required, then the Owner can join.
		this.mongo.remove(Query.query(Criteria.where("businessId").is(b.businessId())), BusinessInvite.class).block();
		post(path, support, reason()).expectStatus().isBadRequest().expectBody()
			.jsonPath("$.errors[0].field").isEqualTo("ownerEmail");
		post(path, support, Map.of("ownerEmail", appUser(randomEmail()).email(), "reason", "Owner changed"))
			.expectStatus().isEqualTo(409).expectBody().jsonPath("$.type").isEqualTo("/problems/email-is-personal");
		String last = randomEmail();
		post(path, support, Map.of("ownerEmail", last, "reason", "Owner changed")).expectStatus().isOk();
		AppUser joined = appUser(last, sender().lastInviteToken(last));
		get("/admin/v1/businesses/" + b.businessId(), support).expectStatus().isOk().expectBody()
			.jsonPath("$.owner.joined").isEqualTo(true)
			.jsonPath("$.owner.userId").isEqualTo(joined.userId());
		post(path, support, Map.of("ownerEmail", randomEmail(), "reason", "Too late now")).expectStatus().isEqualTo(409)
			.expectBody().jsonPath("$.type").isEqualTo("/problems/owner-already-joined");
	}

	/**
	 * The Business console's join: preview VALID, email start (SIGN_UP, CONSOLE), then verify with
	 * the code, a name, the invite token and a browser device; the claims of the console session.
	 */
	JWTClaimsSet ownerJoinsFromTheConsole(String email) throws Exception {
		String token = sender().lastInviteToken(email);
		this.client.get().uri("/v1/business/invites/" + token).exchange().expectStatus().isOk().expectBody()
			.jsonPath("$.status").isEqualTo("VALID")
			.jsonPath("$.businessRole").isEqualTo("OWNER");
		this.client.post().uri("/v1/auth/email/start").header("X-Forwarded-For", randomIp())
			.bodyValue(Map.of("email", email, "intent", "SIGN_UP", "client", "CONSOLE")).exchange().expectStatus().isAccepted();
		Map<String, Object> verify = new HashMap<>(Map.of("email", email, "code", sender().lastCode(email), "device",
				device("browser-1"), "client", "CONSOLE", "displayName", "Console Owner", "inviteToken", token));
		String body = this.client.post().uri("/v1/auth/email/verify").header("X-Forwarded-For", randomIp()).bodyValue(verify)
			.exchange().expectStatus().isOk().expectBody(String.class).returnResult().getResponseBody();
		return SignedJWT.parse(JsonPath.read(body, "$.accessToken")).getJWTClaimsSet();
	}

	@Test
	void adminOnboardedOwnerJoinsFromTheConsole() throws Exception {
		Onboarded b = onboard(signedIn(StaffRole.SUPPORT));
		JWTClaimsSet claims = ownerJoinsFromTheConsole(b.ownerEmail());
		assertThat(claims.getStringClaim("biz")).isEqualTo(b.businessId());
		assertThat(claims.getStringClaim("brole")).isEqualTo("OWNER");
	}

	@Test
	void ownerOfAResentInviteJoinsFromTheConsole() throws Exception {
		Signed support = signedIn(StaffRole.SUPPORT);
		Onboarded b = onboard(support);
		String fixed = randomEmail();
		post("/admin/v1/businesses/" + b.businessId() + "/resend-owner-invite", support,
				Map.of("ownerEmail", fixed, "ownerName", "Right Owner", "reason", "Typo in the email")).expectStatus().isOk();
		JWTClaimsSet claims = ownerJoinsFromTheConsole(fixed);
		assertThat(claims.getStringClaim("biz")).isEqualTo(b.businessId());
		assertThat(claims.getStringClaim("brole")).isEqualTo("OWNER");
	}

	@Test
	void transferIsRefusedBeforeTheOwnerJoins() {
		Signed support = signedIn(StaffRole.SUPPORT);
		Onboarded b = onboard(support);
		post("/admin/v1/businesses/" + b.businessId() + "/transfer-owner", support,
				Map.of("userId", Ids.newId(), "reason", "Owner never joined")).expectStatus().isEqualTo(409)
			.expectBody().jsonPath("$.type").isEqualTo("/problems/owner-not-joined");
		assertThat(events(b.businessId(), "owner.transfer")).isEmpty();
	}

	@Test
	void onboardingTakesNoPlanAndStartsOnTheFreeOne() {
		Signed support = signedIn(StaffRole.SUPPORT);
		Map<String, Object> older = onboardBody("Older client", randomEmail());
		older.put("planCode", "business-plus");
		older.put("seats", 6);
		for (Map<String, Object> body : List.of(onboardBody("No plan", randomEmail()), older)) {
			String created = post("/admin/v1/businesses", support, body).expectStatus().isCreated()
				.expectBody(String.class).returnResult().getResponseBody();
			Business business = this.mongo.findById(JsonPath.<String>read(created, "$.businessId"), Business.class).block();
			assertThat(business.planCode()).isEqualTo(this.catalog.freePlanCode(User.Edition.BUSINESS));
			assertThat(business.seats()).isZero();
		}
	}

	@Test
	void staffGiveAndTakeSeats() {
		AppUser owner = businessOwner();
		String businessId = this.mongo.findById(owner.userId(), User.class).block().businessId();
		String path = "/admin/v1/businesses/" + businessId + "/members/" + owner.userId() + "/seat";
		Signed support = signedIn(StaffRole.SUPPORT);
		patch(path, signedIn(StaffRole.FINANCE), Map.of("usesSeat", false, "reason", "Console only now")).expectStatus().isForbidden();
		patch(path, support, Map.of("usesSeat", false)).expectStatus().isBadRequest();
		patch(path, support, Map.of("usesSeat", false, "reason", "Console only now")).expectStatus().isNoContent();
		appSignIn(owner.email()).expectStatus().isForbidden().expectBody().jsonPath("$.type").isEqualTo("/problems/no-seat");
		patch(path, support, Map.of("usesSeat", true, "reason", "Wants the app now")).expectStatus().isNoContent();
		appSignIn(owner.email()).expectStatus().isOk();
		assertThat(events(businessId, "member.seat-change")).hasSize(2)
			.allSatisfy(e -> assertThat(e.actorType()).isEqualTo(AuditEvent.ActorType.STAFF));
	}

	@Test
	void resendingTheOwnerInviteKeepsOrReplacesTheOwnersName() {
		Signed support = signedIn(StaffRole.SUPPORT);
		Onboarded b = onboard(support);
		String uri = "/admin/v1/businesses/" + b.businessId() + "/resend-owner-invite";
		reasoned(uri, support).expectStatus().isOk();
		assertThat(inviteeName(b.ownerEmail())).isEqualTo("Owner Name");
		post(uri, support, Map.of("ownerName", " Asha Rao ", "reason", "Name was misspelt")).expectStatus().isOk();
		assertThat(inviteeName(b.ownerEmail())).isEqualTo("Asha Rao");
		// Another email may be another person, so the old name isn't carried over.
		String other = randomEmail();
		post(uri, support, Map.of("ownerEmail", other, "reason", "New Owner")).expectStatus().isOk();
		assertThat(inviteeName(other)).isNull();
	}

	String inviteeName(String email) {
		return this.mongo.findOne(Query.query(Criteria.where("emailHash").is(Hashes.sha256(email))), BusinessInvite.class).block()
			.inviteeName();
	}

}
