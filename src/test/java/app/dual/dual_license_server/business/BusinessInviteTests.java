package app.dual.dual_license_server.business;

import static app.dual.dual_license_server.auth.AuthTestSupport.randomEmail;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import app.dual.dual_license_server.auth.AuthTestSupport;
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
		Session billing = member(owner, "BILLING");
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
			.jsonPath("$.inviterName").isEqualTo(AuthTestSupport.GOOGLE_NAME);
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

}
