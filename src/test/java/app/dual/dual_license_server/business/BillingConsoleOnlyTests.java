package app.dual.dual_license_server.business;

import static app.dual.dual_license_server.auth.AuthTestSupport.appleToken;
import static app.dual.dual_license_server.auth.AuthTestSupport.device;
import static app.dual.dual_license_server.auth.AuthTestSupport.randomEmail;
import static app.dual.dual_license_server.auth.AuthTestSupport.randomIp;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.test.web.reactive.server.WebTestClient;

import app.dual.dual_license_server.device.DeviceRepository;

/** Billing members use only the Business console: no seat, no Dual App. */
class BillingConsoleOnlyTests extends BusinessTestBase {

	@Autowired
	DeviceRepository devices;

	BusinessMember memberOf(Session s) {
		return this.members.findByUserId(s.userId()).block();
	}

	@Test
	void billingInvitesTakeNoSeat() {
		Session owner = ownerOf("business-plus", 1);
		Session billing = billing(owner);
		assertThat(memberOf(billing).usesSeat()).isFalse();
		get("/v1/business", owner).expectBody().jsonPath("$.seats.used").isEqualTo(1).jsonPath("$.seats.invited").isEqualTo(0);
		invite(owner, List.of(randomEmail()), "BILLING").expectStatus().isOk();
		invite(owner, List.of(randomEmail()), null).expectStatus().isEqualTo(409);
	}

	@Test
	void billingCannotSignInOrRefreshInTheApp() {
		Session owner = ownerOf("business-pro", 10);
		Session billing = billing(owner);
		google(billing.email(), "SIGN_IN", "install-a", null).expectStatus().isForbidden()
			.expectBody().jsonPath("$.type").isEqualTo("/problems/console-only")
			.jsonPath("$.detail").isEqualTo("Billing members use the Business console, not Dual App.");
		start(billing.email(), "SIGN_IN", null).expectStatus().isAccepted();
		verify(billing.email(), null, null, null).expectStatus().isForbidden()
			.expectBody().jsonPath("$.type").isEqualTo("/problems/console-only");
		refresh(billing).expectStatus().isOk();

		// An app session of a member who is Billing now (role set directly): refresh is refused.
		Session plain = member(owner, null);
		this.mongo.updateFirst(Query.query(Criteria.where("userId").is(plain.userId())),
				Update.update("businessRole", BusinessRole.BILLING), BusinessMember.class).block();
		refresh(plain).expectStatus().isForbidden().expectBody().jsonPath("$.type").isEqualTo("/problems/console-only");
		refresh(plain).expectStatus().isUnauthorized();
	}

	@Test
	void becomingBillingFreesTheSeatAndSignsOutTheAppOnly() {
		Session owner = ownerOf("business-pro", 10);
		Session admin = member(owner, "ADMIN");
		Session console = consoleSignIn(admin.email());
		get("/v1/business", owner).expectBody().jsonPath("$.seats.used").isEqualTo(2);

		patch("/v1/business/members/" + admin.userId(), owner, roleBody("BILLING")).expectStatus().isNoContent();
		assertThat(memberOf(admin).usesSeat()).isFalse();
		assertThat(memberOf(admin).accessChangedAt()).isNotNull();
		assertThat(this.devices.findById(admin.deviceId()).block().revokedAt()).isNotNull();
		assertThat(this.devices.findById(console.deviceId()).block().revokedAt()).isNull();
		get("/v1/business", owner).expectBody().jsonPath("$.seats.used").isEqualTo(1);
	}

	@Test
	void leavingBillingNeedsASeat() {
		Session owner = ownerOf("business-plus", 1);
		Session billing = billing(owner);
		patch("/v1/business/members/" + billing.userId(), owner, roleBody("ADMIN")).expectStatus().isEqualTo(409)
			.expectBody().jsonPath("$.type").isEqualTo("/problems/not-enough-seats")
			.jsonPath("$.freeSeats").isEqualTo(0)
			.jsonPath("$.needed").isEqualTo(1);
		post("/v1/business/transfer-owner", owner, Map.of("userId", billing.userId())).expectStatus().isEqualTo(409)
			.expectBody().jsonPath("$.type").isEqualTo("/problems/not-enough-seats");
		assertThat(memberOf(billing).businessRole()).isEqualTo(BusinessRole.BILLING);

		this.mongo.updateFirst(Query.query(Criteria.where("_id").is(memberOf(owner).businessId())), Update.update("seats", 3),
				Business.class).block();
		patch("/v1/business/members/" + billing.userId(), owner, roleBody(null)).expectStatus().isNoContent();
		assertThat(memberOf(billing).usesSeat()).isTrue();
		patch("/v1/business/members/" + billing.userId(), owner, roleBody("BILLING")).expectStatus().isNoContent();
		post("/v1/business/transfer-owner", owner, Map.of("userId", billing.userId())).expectStatus().isNoContent();
		assertThat(memberOf(billing).businessRole()).isEqualTo(BusinessRole.OWNER);
		assertThat(memberOf(billing).usesSeat()).isTrue();
	}

	void noSeat(WebTestClient.ResponseSpec response) {
		response.expectStatus().isForbidden().expectBody().jsonPath("$.type").isEqualTo("/problems/no-seat")
			.jsonPath("$.title").isEqualTo("No Dual App seat")
			.jsonPath("$.detail").isEqualTo("Your role doesn't include a Dual App seat. Ask your Owner to give you a seat.");
	}

	WebTestClient.ResponseSpec seat(Session caller, String userId, boolean usesSeat) {
		return patch("/v1/business/members/" + userId + "/seat", caller, Map.of("usesSeat", usesSeat));
	}

	@Test
	void anOwnerWithoutASeatUsesOnlyTheConsoleUntilGivenOne() {
		Onboarded b = onboard("business-pro", 5, false);
		Session owner = consoleSignUp(b.ownerEmail());
		noSeat(google(owner.email(), "SIGN_IN", "install-a", null));
		noSeat(this.client.post().uri("/v1/auth/oauth/apple").header("X-Forwarded-For", randomIp())
			.bodyValue(Map.of("idToken", appleToken("a-" + owner.email(), owner.email()), "device", device("install-a"), "intent", "SIGN_IN"))
			.exchange());
		start(owner.email(), "SIGN_IN", null).expectStatus().isAccepted();
		noSeat(verify(owner.email(), null, null, null));
		get("/v1/business", owner).expectStatus().isOk().expectBody().jsonPath("$.seats.used").isEqualTo(0);
		refresh(owner).expectStatus().isOk();

		seat(owner, owner.userId(), true).expectStatus().isNoContent();
		seat(owner, owner.userId(), true).expectStatus().isNoContent();
		get("/v1/business/members/" + owner.userId(), owner).expectStatus().isOk().expectBody().jsonPath("$.usesSeat").isEqualTo(true);
		get("/v1/business", owner).expectBody().jsonPath("$.seats.used").isEqualTo(1);
		Session app = googleSignIn(owner.email(), "install-a");
		post("/v1/licenses", app, Map.of()).expectStatus().isOk();
		assertThat(this.mongo.count(Query.query(Criteria.where("businessId").is(b.businessId()).and("action").is("member.seat-change")),
				AuditEvent.class).block()).isEqualTo(1);

		seat(owner, owner.userId(), false).expectStatus().isNoContent();
		assertThat(this.devices.findById(app.deviceId()).block().revokedAt()).isNotNull();
		get("/v1/business", owner).expectBody().jsonPath("$.seats.used").isEqualTo(0);
		noSeat(google(owner.email(), "SIGN_IN", "install-a", null));
	}

	@Test
	void anAppSessionWithoutASeatGetsNoLicenseAndNoRefresh() {
		Session admin = member(ownerOf("business-pro", 5), "ADMIN");
		this.mongo.updateFirst(Query.query(Criteria.where("userId").is(admin.userId())), Update.update("usesSeat", false),
				BusinessMember.class).block();
		noSeat(post("/v1/licenses", admin, Map.of()));
		noSeat(refresh(admin));
		refresh(admin).expectStatus().isUnauthorized();
	}

	@Test
	void seatsAreGivenByTheOwnerWithinTheTotal() {
		Onboarded b = onboard("business-plus", 1, false);
		Session owner = consoleSignUp(b.ownerEmail());
		Session plain = member(owner, null);
		seat(owner, owner.userId(), true).expectStatus().isEqualTo(409).expectBody()
			.jsonPath("$.type").isEqualTo("/problems/not-enough-seats");
		seat(plain, owner.userId(), true).expectStatus().isForbidden();
		seat(owner, plain.userId(), false).expectStatus().isBadRequest().expectBody().jsonPath("$.errors[0].field").isEqualTo("usesSeat");
		seat(owner, billing(owner).userId(), true).expectStatus().isBadRequest();
		seat(owner, ownerOf("business-pro", 5).userId(), true).expectStatus().isNotFound();
		patch("/v1/business/members/" + owner.userId() + "/seat", owner, Map.of()).expectStatus().isBadRequest();
	}

	@Test
	void anAdminWithoutASeatNeedsOneToBecomeAMemberOrTheOwner() {
		Session owner = ownerOf("business-plus", 2);
		Session admin = member(owner, "ADMIN");
		seat(owner, admin.userId(), false).expectStatus().isNoContent();
		Session plain = member(owner, null);
		patch("/v1/business/members/" + admin.userId(), owner, roleBody(null)).expectStatus().isEqualTo(409);
		post("/v1/business/transfer-owner", owner, Map.of("userId", admin.userId())).expectStatus().isEqualTo(409)
			.expectBody().jsonPath("$.type").isEqualTo("/problems/not-enough-seats");
		post("/v1/business/members/" + plain.userId() + "/remove", owner, Map.of()).expectStatus().isNoContent();
		patch("/v1/business/members/" + admin.userId(), owner, roleBody(null)).expectStatus().isNoContent();
		assertThat(memberOf(admin).usesSeat()).isTrue();
	}

	void seats(Session owner, int total, int used, int invited, int free) {
		get("/v1/business", owner).expectStatus().isOk().expectBody()
			.jsonPath("$.seats.total").isEqualTo(total)
			.jsonPath("$.seats.used").isEqualTo(used)
			.jsonPath("$.seats.invited").isEqualTo(invited)
			.jsonPath("$.seats.free").isEqualTo(free);
		get("/v1/business/stats", owner).expectStatus().isOk().expectBody()
			.jsonPath("$.seats.bought").isEqualTo(total)
			.jsonPath("$.seats.used").isEqualTo(used)
			.jsonPath("$.seats.pendingInvites").isEqualTo(invited);
	}

	/** The seat the Owner gives up can be used for an invite, on the free plan (included seats) and a paid one (bought). */
	@Test
	void anOwnerWithoutASeatIsNotCounted() {
		for (String plan : List.of("business-free", "business-plus")) {
			Session owner = ownerOf(plan, 2);
			invite(owner, List.of(randomEmail()), null).expectStatus().isOk();
			seats(owner, 2, 1, 1, 0);
			invite(owner, List.of(randomEmail()), null).expectStatus().isEqualTo(409);

			// The Owner's app session ends with the seat; the console keeps working.
			Session console = consoleSignIn(owner.email());
			seat(console, owner.userId(), false).expectStatus().isNoContent();
			seats(console, 2, 0, 1, 1);
			invite(console, List.of(randomEmail()), null).expectStatus().isOk();
			seats(console, 2, 0, 2, 0);
		}
	}

}
