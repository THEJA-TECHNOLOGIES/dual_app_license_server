package app.dual.dual_license_server.business;

import static app.dual.dual_license_server.auth.AuthTestSupport.appleToken;
import static app.dual.dual_license_server.auth.AuthTestSupport.device;
import static app.dual.dual_license_server.auth.AuthTestSupport.randomEmail;
import static app.dual.dual_license_server.auth.AuthTestSupport.randomIp;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.jayway.jsonpath.JsonPath;
import com.nimbusds.jwt.JWTClaimsSet;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import app.dual.dual_license_server.billing.PlanCatalog;
import app.dual.dual_license_server.common.Hashes;
import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.user.Identity;
import app.dual.dual_license_server.user.SignInIdentity;
import app.dual.dual_license_server.user.User;
import app.dual.dual_license_server.user.UserService;

/** Dev onboarding and joining a Business at sign-up. */
class BusinessJoinTests extends BusinessTestBase {

	static final Map<String, Object> OLD_CONTACT_FIELDS = Map.of("billingEmail", "not an email", "contactName", "Asha Rao",
			"contactPhone", "+919876543210");

	@Autowired
	UserService userService;

	@Autowired
	BusinessService businessService;

	@Autowired
	PlanCatalog catalog;

	@Test
	void onboardingCreatesTheBusinessAndAnOwnerInvite() {
		Onboarded b = onboardOnly(true);
		Business business = this.businesses.findById(b.businessId()).block();
		assertThat(business.status()).isEqualTo(Business.Status.ACTIVE);
		assertThat(business.planCode()).isEqualTo(this.catalog.freePlanCode(User.Edition.BUSINESS));
		assertThat(business.seats()).isZero();
		BusinessInvite invite = this.invites.findByTokenHash(Hashes.sha256(b.inviteToken())).block();
		assertThat(invite.businessRole()).isEqualTo(BusinessRole.OWNER);
		assertThat(invite.businessId()).isEqualTo(b.businessId());
		assertThat(sender().lastInviteToken(b.ownerEmail())).isEqualTo(b.inviteToken());
	}

	@Test
	void theOldContactFieldsAreIgnored() {
		Map<String, Object> body = new HashMap<>(Map.of("name", "Acme", "ownerEmail", randomEmail(), "ownerName", "O",
				"planCode", "business-free"));
		body.putAll(OLD_CONTACT_FIELDS);
		this.client.post().uri("/dev/businesses").bodyValue(body).exchange().expectStatus().isCreated();
		Session owner = ownerOf("business-free", 0);
		Map<String, Object> change = new HashMap<>(OLD_CONTACT_FIELDS);
		change.put("industry", "Retail");
		this.client.patch().uri("/v1/business").headers(h -> h.setBearerAuth(owner.access())).bodyValue(change).exchange()
			.expectStatus().isOk().expectBody()
			.jsonPath("$.industry").isEqualTo("Retail")
			.jsonPath("$.billingEmail").doesNotExist()
			.jsonPath("$.contactName").doesNotExist()
			.jsonPath("$.contactPhone").doesNotExist();
	}

	@Test
	void aStoredBusinessWithTheOldContactFieldsStillLoadsAndLosesThemWhenSaved() {
		String id = onboard("business-free", 0, true).businessId();
		Query byId = Query.query(Criteria.where("_id").is(id));
		this.mongo.updateFirst(byId, new Update().set("billingEmail", "old@acme.example").set("contactName", "Asha Rao")
			.set("contactPhoneEnc", "v1:old"), "businesses").block();
		this.businesses.save(this.businesses.findById(id).block()).block();
		assertThat(this.mongo.findOne(byId, org.bson.Document.class, "businesses").block())
			.doesNotContainKeys("billingEmail", "contactName", "contactPhoneEnc");
	}

	@Test
	void billingEmailsGoToTheInvitedOwnerThenTheOwnersCurrentEmail() {
		Onboarded b = onboard("business-free", 0, true);
		Business business = this.businesses.findById(b.businessId()).block();
		assertThat(this.businessService.billingRecipient(business).block())
			.isEqualTo(new BusinessService.BillingRecipient(b.ownerEmail(), business.name()));

		Session owner = googleSignUp(b.ownerEmail());
		User user = this.users.findById(owner.userId()).block();
		String changed = randomEmail();
		this.users.save(user.withEmail(changed)).block();
		assertThat(this.businessService.billingRecipient(this.businesses.findById(b.businessId()).block()).block())
			.isEqualTo(new BusinessService.BillingRecipient(changed, user.displayName()));

		// Neither an Owner nor an invite: nobody to email.
		assertThat(this.businessService.billingRecipient(business.withId(Ids.newId())).blockOptional()).isEmpty();
	}

	@Test
	void onboardingRefusesAnEmailThatHasAnAccount() {
		String email = randomEmail();
		googleSignUp(email);
		Map<String, Object> body = new HashMap<>(Map.of("name", "Acme", "ownerEmail", email, "ownerName", "O",
				"planCode", "business-free"));
		this.client.post().uri("/dev/businesses").bodyValue(body).exchange()
			.expectStatus().isEqualTo(409).expectBody().jsonPath("$.type").isEqualTo("/problems/email-in-use");
	}

	@Test
	void ownerJoinsWithEmailSignUp() throws Exception {
		Onboarded b = onboard("business-free", 0, true);
		this.client.post().uri("/v1/auth/email/start").header("X-Forwarded-For", randomIp())
			.bodyValue(Map.of("email", b.ownerEmail(), "intent", "SIGN_UP")).exchange().expectStatus().isAccepted();
		String code = sender().lastCode(b.ownerEmail());
		String body = this.client.post().uri("/v1/auth/email/verify").header("X-Forwarded-For", randomIp())
			.bodyValue(Map.of("email", b.ownerEmail(), "code", code, "device", device("install-a"), "displayName", "Asha",
					"inviteToken", b.inviteToken()))
			.exchange().expectStatus().isOk().expectBody(String.class).returnResult().getResponseBody();
		assertJoinedAsOwner(session(body, b.ownerEmail()), b, "business-free");
	}

	@Test
	void ownerJoinsWithGoogleSignUp() throws Exception {
		Onboarded b = onboard("business-pro", 10, true);
		assertJoinedAsOwner(googleSignUp(b.ownerEmail()), b, "business-pro");
	}

	void assertJoinedAsOwner(Session s, Onboarded b, String plan) throws Exception {
		User user = this.users.findById(s.userId()).block();
		assertThat(user.edition()).isEqualTo(User.Edition.BUSINESS);
		assertThat(user.businessId()).isEqualTo(b.businessId());
		assertThat(user.planCode()).isEqualTo(plan);
		BusinessMember member = this.members.findByUserId(s.userId()).block();
		assertThat(member.businessRole()).isEqualTo(BusinessRole.OWNER);
		assertThat(member.usesSeat()).isTrue();
		assertThat(this.businesses.findById(b.businessId()).block().ownerUserId()).isEqualTo(s.userId());
		assertThat(this.invites.findByTokenHash(Hashes.sha256(b.inviteToken())).block().isPending(Instant.now())).isFalse();
		this.client.get().uri("/v1/business/invites/{t}", b.inviteToken()).exchange().expectStatus().isOk()
			.expectBody().jsonPath("$.status").isEqualTo("USED");
		JWTClaimsSet claims = s.claims();
		assertThat(claims.getStringClaim("ed")).isEqualTo("BUSINESS");
		assertThat(claims.getStringClaim("biz")).isEqualTo(b.businessId());
		assertThat(claims.getStringClaim("brole")).isEqualTo("OWNER");
		assertThat(claims.getStringClaim("plan")).isEqualTo(plan);
	}

	@Test
	void ownerWhoDoesNotUseDualAppTakesNoSeat() {
		Onboarded b = onboard("business-free", 0, false);
		Session owner = consoleSignUp(b.ownerEmail());
		assertThat(this.members.findByUserId(owner.userId()).block().usesSeat()).isFalse();
		get("/v1/business", owner).expectStatus().isOk().expectBody()
			.jsonPath("$.seats.total").isEqualTo(2)
			.jsonPath("$.seats.used").isEqualTo(0)
			.jsonPath("$.seats.free").isEqualTo(2);
	}

	@Test
	void expiredInviteIs410WithItsTokenAndIgnoredWithout() {
		Onboarded b = onboard("business-free", 0, true);
		this.mongo.updateFirst(Query.query(Criteria.where("businessId").is(b.businessId())),
				Update.update("expiresAt", Instant.now().minusSeconds(60)), BusinessInvite.class).block();
		google(b.ownerEmail(), "SIGN_UP", "install-a", b.inviteToken()).expectStatus().isEqualTo(410)
			.expectBody().jsonPath("$.type").isEqualTo("/problems/invite-expired");
		Session personal = googleSignUp(b.ownerEmail());
		User user = this.users.findById(personal.userId()).block();
		assertThat(user.edition()).isEqualTo(User.Edition.PERSONAL);
		assertThat(user.businessId()).isNull();
		assertThat(this.members.findByUserId(personal.userId()).block()).isNull();
		this.client.get().uri("/v1/business/invites/{t}", b.inviteToken()).exchange().expectStatus().isOk()
			.expectBody().jsonPath("$.status").isEqualTo("EXPIRED");
	}

	@Test
	void suspendedBusinessCannotBeJoined() {
		Onboarded b = onboard("business-free", 0, true);
		this.mongo.updateFirst(Query.query(Criteria.where("_id").is(b.businessId())),
				Update.update("status", Business.Status.SUSPENDED), Business.class).block();
		google(b.ownerEmail(), "SIGN_UP", "install-a", null).expectStatus().isForbidden()
			.expectBody().jsonPath("$.type").isEqualTo("/problems/business-suspended");
		assertThat(this.users.findByEmail(b.ownerEmail()).block()).isNull();
	}

	@Test
	void unknownInviteTokenIs404() {
		this.client.get().uri("/v1/business/invites/{t}", "nope").exchange().expectStatus().isNotFound()
			.expectBody().jsonPath("$.type").isEqualTo("/problems/invite-not-found");
	}

	/** A brand-new user joining writes the join to the audit log in the same transaction, whoever joins and from wherever. */
	@Test
	void everyFirstJoinIsAudited() {
		Onboarded app = onboard("business-pro", 10, true);
		Session owner = googleSignUp(app.ownerEmail());
		assertJoinAudited(owner.userId(), "OWNER", "Owner Name");
		Onboarded console = onboard("business-pro", 10, true);
		assertJoinAudited(consoleSignUp(console.ownerEmail()).userId(), "OWNER", "Console Name");
		assertJoinAudited(member(owner, null).userId(), "MEMBER", "Google Name");
		assertJoinAudited(billing(owner).userId(), "BILLING", "Console Name");

		// Sign-up always asks for a name; a user without one must still be able to join.
		String email = randomEmail();
		invite(owner, List.of(email), null).expectStatus().isOk();
		User nameless = this.userService.create(new SignInIdentity(Identity.Provider.EMAIL, email, email, true, null), null,
				sender().lastInviteToken(email)).block();
		assertJoinAudited(nameless.id(), "MEMBER", null);
	}

	void assertJoinAudited(String userId, String role, String name) {
		assertThat(this.mongo.find(Query.query(Criteria.where("actorUserId").is(userId).and("action").is("member.join")), AuditEvent.class)
			.collectList().block()).singleElement().satisfies(event -> {
				assertThat(event.targetLabel()).isEqualTo(name);
				assertThat(event.actorName()).isEqualTo(name);
				assertThat(event.details()).containsEntry("businessRole", role);
			});
	}

	@Test
	void onboardingIgnoresAPlanAndSeats() {
		// Older clients still send them.
		Map<String, Object> body = new HashMap<>(Map.of("name", "Acme", "ownerEmail", randomEmail(), "ownerName", "O",
				"planCode", "business-plus", "seats", 5));
		String created = this.client.post().uri("/dev/businesses").bodyValue(body).exchange().expectStatus().isCreated()
			.expectBody(String.class).returnResult().getResponseBody();
		Business business = this.businesses.findById(JsonPath.<String>read(created, "$.businessId")).block();
		assertThat(business.planCode()).isEqualTo(this.catalog.freePlanCode(User.Edition.BUSINESS));
		assertThat(business.seats()).isZero();
	}

	String nameOf(Session s) {
		return this.users.findById(s.userId()).block().displayName();
	}

	@Test
	void theOwnersNameFromOnboardingIsUsedWhenTheSignUpSendsNone() {
		// Console email code.
		Onboarded console = onboard("business-free", 0, true);
		this.client.get().uri("/v1/business/invites/{t}", console.inviteToken()).exchange().expectStatus().isOk().expectBody()
			.jsonPath("$.inviteeName").isEqualTo("Owner Name");
		start(console.ownerEmail(), "SIGN_UP", "CONSOLE").expectStatus().isAccepted();
		Session joined = session(verify(console.ownerEmail(), "CONSOLE", null, console.inviteToken()).expectStatus().isOk()
			.expectBody(String.class).returnResult().getResponseBody(), console.ownerEmail());
		assertThat(nameOf(joined)).isEqualTo("Owner Name");
		assertThat(this.invites.findByTokenHash(Hashes.sha256(console.inviteToken())).block().inviteeName()).isNull();

		// App email code.
		Onboarded app = onboard("business-free", 0, true);
		start(app.ownerEmail(), "SIGN_UP", null).expectStatus().isAccepted();
		assertThat(nameOf(session(verify(app.ownerEmail(), null, " ", null).expectStatus().isOk().expectBody(String.class)
			.returnResult().getResponseBody(), app.ownerEmail()))).isEqualTo("Owner Name");

		// Google, Apple, and the sign-up offered after a sign-in.
		assertThat(nameOf(ownerOf("business-free", 0))).isEqualTo("Owner Name");
		String apple = onboard("business-free", 0, true).ownerEmail();
		assertThat(nameOf(session(this.client.post().uri("/v1/auth/oauth/apple").header("X-Forwarded-For", randomIp())
			.bodyValue(Map.of("idToken", appleToken("a-" + apple, apple), "device", device("install-a"), "intent", "SIGN_UP"))
			.exchange().expectStatus().isOk().expectBody(String.class).returnResult().getResponseBody(), apple))).isEqualTo("Owner Name");
		String offered = onboard("business-free", 0, true).ownerEmail();
		start(offered, "SIGN_IN", null).expectStatus().isNotFound().expectBody()
			.jsonPath("$.invite").isEqualTo(Map.of("hasName", true));
		google(offered, "SIGN_IN", "install-a", null).expectStatus().isNotFound().expectBody()
			.jsonPath("$.invite.inviteeName").isEqualTo("Owner Name")
			.jsonPath("$.invite.businessName").isNotEmpty();
		String signUpToken = JsonPath.read(google(offered, "SIGN_IN", "install-a", null).expectStatus().isNotFound()
			.expectBody(String.class).returnResult().getResponseBody(), "$.signUpToken");
		assertThat(nameOf(session(this.client.post().uri("/v1/auth/oauth/sign-up").header("X-Forwarded-For", randomIp())
			.bodyValue(Map.of("signUpToken", signUpToken, "device", device("install-a"))).exchange().expectStatus().isOk()
			.expectBody(String.class).returnResult().getResponseBody(), offered))).isEqualTo("Owner Name");
	}

	@Test
	void aTypedNameWinsAndWithoutAnyNameSignUpIsStillRefused() {
		assertThat(nameOf(consoleSignUp(onboard("business-free", 0, true).ownerEmail()))).isEqualTo("Console Name");

		// A member invite has no name to use, and its preview shows none.
		String email = randomEmail();
		invite(ownerOf("business-free", 0), List.of(email), null).expectStatus().isOk();
		this.client.get().uri("/v1/business/invites/{t}", sender().lastInviteToken(email)).exchange().expectStatus().isOk()
			.expectBody().jsonPath("$.inviteeName").isEmpty();
		for (String nameless : List.of(email, randomEmail())) {
			start(nameless, "SIGN_UP", null).expectStatus().isAccepted();
			verify(nameless, null, null, null).expectStatus().isBadRequest().expectBody()
				.jsonPath("$.errors[0].field").isEqualTo("displayName")
				.jsonPath("$.errors[0].message").isEqualTo("must not be blank");
			// The code is still good.
			verify(nameless, null, "Ravi", null).expectStatus().isOk();
		}
	}

}
