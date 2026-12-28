package app.dual.dual_license_server.business;

import static app.dual.dual_license_server.auth.AuthTestSupport.appleToken;
import static app.dual.dual_license_server.auth.AuthTestSupport.device;
import static app.dual.dual_license_server.auth.AuthTestSupport.randomEmail;
import static app.dual.dual_license_server.auth.AuthTestSupport.randomIp;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import app.dual.dual_license_server.common.Hashes;

class BusinessInviteTests extends BusinessTestBase {

	BusinessInvite inviteFor(String businessId, String email) {
		return this.invites.findByBusinessIdAndEmailHash(businessId, Hashes.sha256(email)).block();
	}

	String businessId(Session s) {
		return this.members.findByUserId(s.userId()).block().businessId();
	}

	@Test
	void notEnoughSeatsRefusesTheWholeRequest() {
		Session owner = ownerOf("business-plus", 3);
		Session admin = member(owner, "ADMIN");
		String a = randomEmail();
		String b = randomEmail();
		invite(admin, List.of(a, b), null).expectStatus().isEqualTo(409).expectBody()
			.jsonPath("$.type").isEqualTo("/problems/not-enough-seats")
			.jsonPath("$.freeSeats").isEqualTo(1)
			.jsonPath("$.needed").isEqualTo(2);
		assertThat(sender().lastInviteToken(a)).isNull();
		assertThat(inviteFor(businessId(owner), a)).isNull();
		invite(admin, List.of(a), null).expectStatus().isOk().expectBody().jsonPath("$.results[0].outcome").isEqualTo("INVITED");
	}

	@Test
	void personalEmailsAndMembersAreRefusedPerEmail() {
		Session owner = ownerOf("business-pro", 10);
		Session member = member(owner, null);
		String personal = randomEmail();
		googleSignUp(personal);
		Session otherOwner = ownerOf("business-pro", 10);
		String fresh = randomEmail();
		String body = invite(owner, List.of(personal, member.email(), otherOwner.email(), fresh), null)
			.expectStatus().isOk().expectBody(String.class).returnResult().getResponseBody();
		assertThat((List<String>) JsonPath.read(body, "$.results[*].outcome"))
			.containsExactly("EMAIL_IS_PERSONAL", "ALREADY_MEMBER", "ALREADY_MEMBER", "INVITED");
		assertThat(sender().lastInviteToken(fresh)).isNotNull();
		assertThat(sender().lastInviteToken(personal)).isNull();
	}

	@Test
	void billingCannotInviteAndAdminCannotInviteAdmins() {
		Session owner = ownerOf("business-pro", 10);
		Session billing = billing(owner);
		Session admin = member(owner, "ADMIN");
		invite(billing, List.of(randomEmail()), null).expectStatus().isForbidden()
			.expectBody().jsonPath("$.type").isEqualTo("/problems/business-role-required");
		invite(admin, List.of(randomEmail()), "ADMIN").expectStatus().isForbidden();
		invite(admin, List.of(randomEmail()), "BILLING").expectStatus().isForbidden();
		invite(owner, List.of(randomEmail()), "OWNER").expectStatus().isBadRequest();
		invite(admin, List.of(randomEmail()), null).expectStatus().isOk();
		Session plain = member(owner, null);
		invite(plain, List.of(randomEmail()), null).expectStatus().isForbidden();
	}

	@Test
	void resendReplacesTheTokenAndResetsTheExpiry() {
		Session owner = ownerOf("business-pro", 10);
		String email = randomEmail();
		invite(owner, List.of(email), null).expectStatus().isOk();
		String first = sender().lastInviteToken(email);
		BusinessInvite before = inviteFor(businessId(owner), email);
		this.mongo.updateFirst(Query.query(Criteria.where("_id").is(before.id())),
				Update.update("expiresAt", Instant.now().plus(Duration.ofDays(1))), BusinessInvite.class).block();

		invite(owner, List.of(email), null).expectStatus().isOk().expectBody().jsonPath("$.results[0].outcome").isEqualTo("RESENT");
		String second = sender().lastInviteToken(email);
		BusinessInvite after = inviteFor(businessId(owner), email);
		assertThat(second).isNotEqualTo(first);
		assertThat(after.id()).isEqualTo(before.id());
		assertThat(after.expiresAt()).isAfter(Instant.now().plus(Duration.ofDays(6)));
		this.client.get().uri("/v1/business/invites/{t}", first).exchange().expectStatus().isNotFound();
		this.client.get().uri("/v1/business/invites/{t}", second).exchange().expectStatus().isOk().expectBody()
			.jsonPath("$.status").isEqualTo("VALID")
			.jsonPath("$.email").value(masked -> assertThat((String) masked).contains("***@").doesNotContain(email))
			.jsonPath("$.inviterName").isEqualTo("Owner Name");
	}

	@Test
	void revokingAnInviteFreesItsSeat() {
		Session owner = ownerOf("business-plus", 2);
		String a = randomEmail();
		invite(owner, List.of(a), null).expectStatus().isOk();
		invite(owner, List.of(randomEmail()), null).expectStatus().isEqualTo(409);
		String id = JsonPath.read(get("/v1/business/members", owner).expectStatus().isOk().expectBody(String.class)
			.returnResult().getResponseBody(), "$.invites[0].id");
		delete("/v1/business/invites/" + id, owner).expectStatus().isNoContent();
		delete("/v1/business/invites/" + id, owner).expectStatus().isNotFound();
		invite(owner, List.of(randomEmail()), null).expectStatus().isOk();
	}

	@Test
	void anotherBusinessCannotRevokeAnInvite() {
		Session owner = ownerOf("business-pro", 10);
		invite(owner, List.of(randomEmail()), null).expectStatus().isOk();
		String id = JsonPath.read(get("/v1/business/members", owner).expectBody(String.class).returnResult().getResponseBody(),
				"$.invites[0].id");
		delete("/v1/business/invites/" + id, ownerOf("business-pro", 10)).expectStatus().isNotFound();
		this.client.delete().uri("/v1/business/invites/" + id).exchange().expectStatus().isUnauthorized();
	}

	@Test
	void previewNeedsNoToken() {
		Session owner = ownerOf("business-pro", 10);
		String email = randomEmail();
		invite(owner, List.of(email), "BILLING").expectStatus().isOk();
		this.client.get().uri("/v1/business/invites/{t}", sender().lastInviteToken(email)).exchange().expectStatus().isOk()
			.expectBody().jsonPath("$.businessRole").isEqualTo("BILLING").jsonPath("$.businessName").isNotEmpty();
	}

	@Test
	void theWebsiteMayReadThePreview() {
		Session owner = ownerOf("business-pro", 10);
		String email = randomEmail();
		invite(owner, List.of(email), null).expectStatus().isOk();
		for (String origin : List.of("https://dualapp.theja.in", "https://test-dualapp.theja.in")) {
			this.client.get().uri("/v1/business/invites/{t}", sender().lastInviteToken(email)).header("Origin", origin).exchange()
				.expectStatus().isOk().expectHeader().valueEquals("Access-Control-Allow-Origin", origin);
		}
	}

	@Test
	void signingInWithAnInvitedEmailMentionsTheInvite() {
		Session owner = ownerOf("business-pro", 10);
		String email = randomEmail();
		invite(owner, List.of(email), null).expectStatus().isOk();
		String business = this.businesses.findById(this.members.findByUserId(owner.userId()).block().businessId()).block().name();
		google(email, "SIGN_IN", "install-a", null).expectStatus().isNotFound().expectBody()
			.jsonPath("$.type").isEqualTo("/problems/account-not-found")
			.jsonPath("$.signUpToken").isNotEmpty()
			.jsonPath("$.invite.businessName").isEqualTo(business);
		this.client.post().uri("/v1/auth/oauth/apple").header("X-Forwarded-For", randomIp())
			.bodyValue(Map.of("idToken", appleToken("a-" + email, email), "device", device("install-a"), "intent", "SIGN_IN"))
			.exchange().expectStatus().isNotFound().expectBody().jsonPath("$.invite.businessName").isEqualTo(business);
		// The email isn't proven here, so the Business isn't named.
		start(email, "SIGN_IN", null).expectStatus().isNotFound().expectBody()
			.jsonPath("$.type").isEqualTo("/problems/account-not-found")
			.jsonPath("$.invite").isEqualTo(Map.of("hasName", false));
		google(email, "SIGN_IN", "install-a", null).expectBody().jsonPath("$.invite.inviteeName").doesNotExist();

		this.mongo.updateFirst(Query.query(Criteria.where("emailHash").is(Hashes.sha256(email))),
				Update.update("expiresAt", Instant.now().minusSeconds(60)), BusinessInvite.class).block();
		google(email, "SIGN_IN", "install-a", null).expectStatus().isNotFound().expectBody().jsonPath("$.invite").doesNotExist();
		start(email, "SIGN_IN", null).expectStatus().isNotFound().expectBody().jsonPath("$.invite").doesNotExist();
	}

	String workspace(Session owner, String name) {
		return JsonPath.read(post("/v1/business/workspaces", owner, Map.of("name", name)).expectStatus().isCreated()
			.expectBody(String.class).returnResult().getResponseBody(), "$.id");
	}

	String resendUri(String email, Session owner) {
		return "/v1/business/invites/" + inviteFor(businessId(owner), email).id() + "/resend";
	}

	@Test
	void resendingKeepsTheRolesAndReplacesTheLink() {
		Session owner = ownerOf("business-pro", 10);
		String shop = workspace(owner, "Shop");
		String cafe = workspace(owner, "Cafe");
		String email = randomEmail();
		post("/v1/business/invites", owner, Map.of("emails", List.of(email), "businessRole", "ADMIN", "workspaceRoles",
				List.of(Map.of("workspaceId", shop, "role", "MANAGER"), Map.of("workspaceId", cafe, "role", "MEMBER"))))
			.expectStatus().isOk();
		String first = sender().lastInviteToken(email);
		BusinessInvite before = inviteFor(businessId(owner), email);
		this.mongo.updateFirst(Query.query(Criteria.where("_id").is(before.id())),
				Update.update("expiresAt", Instant.now().plus(Duration.ofDays(1))), BusinessInvite.class).block();
		get("/v1/business/members", owner).expectStatus().isOk().expectBody()
			.jsonPath("$.invites[0].workspaceRoles[0].workspaceId").isEqualTo(shop)
			.jsonPath("$.invites[0].workspaceRoles[0].workspaceName").isEqualTo("Shop")
			.jsonPath("$.invites[0].workspaceRoles[0].role").isEqualTo("MANAGER")
			.jsonPath("$.invites[0].workspaceRoles[1].role").isEqualTo("MEMBER");

		post(resendUri(email, owner), owner, Map.of()).expectStatus().isOk().expectBody()
			.jsonPath("$.id").isEqualTo(before.id())
			.jsonPath("$.email").isEqualTo(email)
			.jsonPath("$.businessRole").isEqualTo("ADMIN")
			.jsonPath("$.workspaceRoles.length()").isEqualTo(2);
		BusinessInvite after = inviteFor(businessId(owner), email);
		assertThat(after.businessRole()).isEqualTo(BusinessRole.ADMIN);
		assertThat(after.workspaceRoles()).isEqualTo(before.workspaceRoles());
		assertThat(after.usesSeat()).isTrue();
		assertThat(after.expiresAt()).isAfter(Instant.now().plus(Duration.ofDays(6)));
		String second = sender().lastInviteToken(email);
		assertThat(second).isNotEqualTo(first);
		this.client.get().uri("/v1/business/invites/{t}", first).exchange().expectStatus().isNotFound();
		this.client.get().uri("/v1/business/invites/{t}", second).exchange().expectStatus().isOk();

		// An archived workspace is left out and doesn't stop a resend.
		post("/v1/business/workspaces/" + cafe + "/archive", owner, Map.of()).expectStatus().is2xxSuccessful();
		post(resendUri(email, owner), owner, Map.of()).expectStatus().isOk().expectBody()
			.jsonPath("$.workspaceRoles.length()").isEqualTo(1)
			.jsonPath("$.workspaceRoles[0].workspaceName").isEqualTo("Shop");
	}

	@Test
	void resendingFollowsTheRulesOfSending() {
		Session owner = ownerOf("business-pro", 10);
		Session admin = member(owner, "ADMIN");
		String billing = randomEmail();
		String plain = randomEmail();
		invite(owner, List.of(billing), "BILLING").expectStatus().isOk();
		invite(owner, List.of(plain), null).expectStatus().isOk();
		post(resendUri(billing, owner), admin, Map.of()).expectStatus().isForbidden()
			.expectBody().jsonPath("$.type").isEqualTo("/problems/business-role-required");
		post(resendUri(billing, owner), owner, Map.of()).expectStatus().isOk().expectBody().jsonPath("$.businessRole").isEqualTo("BILLING");
		post(resendUri(plain, owner), admin, Map.of()).expectStatus().isOk().expectBody().jsonPath("$.workspaceRoles").isEmpty();
		post(resendUri(plain, owner), member(owner, null), Map.of()).expectStatus().isForbidden();
		post(resendUri(plain, owner), ownerOf("business-pro", 10), Map.of()).expectStatus().isNotFound()
			.expectBody().jsonPath("$.type").isEqualTo("/problems/invite-not-found");

		this.mongo.updateFirst(Query.query(Criteria.where("emailHash").is(Hashes.sha256(plain))),
				Update.update("expiresAt", Instant.now().minusSeconds(60)), BusinessInvite.class).block();
		post(resendUri(plain, owner), owner, Map.of()).expectStatus().isNotFound();
		// The person made a Personal account meanwhile: they can't join with this invite.
		googleSignUp(plain);
		this.mongo.updateFirst(Query.query(Criteria.where("emailHash").is(Hashes.sha256(plain))),
				Update.update("expiresAt", Instant.now().plusSeconds(600)), BusinessInvite.class).block();
		post(resendUri(plain, owner), owner, Map.of()).expectStatus().isEqualTo(409)
			.expectBody().jsonPath("$.type").isEqualTo("/problems/email-is-personal");
	}

}
