package app.dual.dual_license_server.business;

import static app.dual.dual_license_server.auth.AuthTestSupport.device;
import static app.dual.dual_license_server.auth.AuthTestSupport.randomEmail;
import static app.dual.dual_license_server.auth.AuthTestSupport.randomIp;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

import com.nimbusds.jwt.JWTClaimsSet;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import app.dual.dual_license_server.common.Hashes;
import app.dual.dual_license_server.user.User;

/** Dev onboarding and joining a Business at sign-up. */
class BusinessJoinTests extends BusinessTestBase {

	@Test
	void onboardingCreatesTheBusinessAndAnOwnerInvite() {
		Onboarded b = onboard("business-plus", 5, true);
		Business business = this.businesses.findById(b.businessId()).block();
		assertThat(business.status()).isEqualTo(Business.Status.ACTIVE);
		assertThat(business.planCode()).isEqualTo("business-plus");
		assertThat(business.contactPhoneEnc()).startsWith("v1:");
		BusinessInvite invite = this.invites.findByTokenHash(Hashes.sha256(b.inviteToken())).block();
		assertThat(invite.businessRole()).isEqualTo(BusinessRole.OWNER);
		assertThat(invite.businessId()).isEqualTo(b.businessId());
		assertThat(sender().lastInviteToken(b.ownerEmail())).isEqualTo(b.inviteToken());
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
		Session owner = googleSignUp(b.ownerEmail());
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

}
