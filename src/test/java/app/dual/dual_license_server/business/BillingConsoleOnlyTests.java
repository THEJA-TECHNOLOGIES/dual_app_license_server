package app.dual.dual_license_server.business;

import static app.dual.dual_license_server.auth.AuthTestSupport.randomEmail;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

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

}
