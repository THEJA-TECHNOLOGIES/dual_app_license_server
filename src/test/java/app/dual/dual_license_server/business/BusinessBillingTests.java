package app.dual.dual_license_server.business;

import static app.dual.dual_license_server.auth.AuthTestSupport.randomEmail;
import static app.dual.dual_license_server.billing.BillingTestSupport.RAZORPAY;
import static app.dual.dual_license_server.billing.BillingTestSupport.checkoutResult;
import static app.dual.dual_license_server.billing.BillingTestSupport.eventually;
import static app.dual.dual_license_server.billing.BillingTestSupport.periodEnd;
import static app.dual.dual_license_server.billing.BillingTestSupport.priceId;
import static app.dual.dual_license_server.billing.BillingTestSupport.until;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.JsonNode;

import app.dual.dual_license_server.billing.BillingPeriod;
import app.dual.dual_license_server.billing.BillingTestSupport;
import app.dual.dual_license_server.billing.Subscription;
import app.dual.dual_license_server.billing.Subscription.Status;
import app.dual.dual_license_server.billing.SubscriptionService;
import app.dual.dual_license_server.common.Ids;

/** Business plans through Razorpay: per-seat checkout, seats, plan changes and what payment trouble does. */
class BusinessBillingTests extends BusinessTestBase {

	static final String BILLING = "/v1/business/billing";

	/** What a RESTRICTED or lapsed Business gets in tests: the old codes are seeded too and sort first. */
	static final String FREE = "business-free";

	@Autowired
	SubscriptionService subscriptions;

	@DynamicPropertySource
	static void providers(DynamicPropertyRegistry registry) {
		BillingTestSupport.register(registry);
	}

	@BeforeEach
	void prepareBilling() {
		BillingTestSupport.prepare(this.mongo);
	}

	static Instant inDays(long days) {
		return Instant.ofEpochSecond(Instant.now().plus(Duration.ofDays(days)).getEpochSecond());
	}

	static Map<String, Object> order(String planCode, int seats) {
		return Map.of("planCode", planCode, "period", "MONTHLY", "seats", seats);
	}

	static void problem(WebTestClient.ResponseSpec response, int status, String type) {
		response.expectStatus().isEqualTo(status).expectBody().jsonPath("$.type").isEqualTo("/problems/" + type);
	}

	Business business(Session s) {
		return this.businesses.findById(this.members.findByUserId(s.userId()).block().businessId()).block();
	}

	String planOf(Session s) {
		return this.users.findById(s.userId()).block().planCode();
	}

	String checkout(Session owner, String planCode, int seats) {
		return JsonPath.read(post(BILLING + "/subscription", owner, order(planCode, seats)).expectStatus().isOk().expectBody(String.class)
			.returnResult().getResponseBody(), "$.subscriptionId");
	}

	void event(String type, String subscriptionId, Map<String, Object> fields) {
		BillingTestSupport.razorpay(this.client, type, subscriptionId, fields, null);
	}

	/** Checkout and first charge; the fakes' records are cleared. */
	String subscribed(Session owner, String planCode, int seats) {
		String id = checkout(owner, planCode, seats);
		event("subscription.activated", id, until(inDays(30)));
		RAZORPAY.reset();
		return id;
	}

	Subscription subscription(String externalId) {
		return BillingTestSupport.byExternalId(this.mongo, externalId);
	}

	JsonNode patched(String subscriptionId) {
		return RAZORPAY.requests("PATCH", subscriptionId).getLast().json();
	}

	void emailed(Session s, String template) {
		eventually(() -> sender().billingEmails().contains(s.email() + " " + template));
	}

	long audited(Session owner, String action) {
		return this.mongo.count(Query.query(Criteria.where("businessId").is(business(owner).id()).and("action").is(action)),
				AuditEvent.class).block();
	}

	@Test
	void checkoutChargesPerSeat() {
		Session owner = ownerOf("business_free", 0);
		post(BILLING + "/subscription", owner, order("business_plus", 7)).expectStatus().isOk()
			.expectBody().jsonPath("$.quantity").isEqualTo(7).jsonPath("$.amount").isEqualTo(7 * 19900);
		JsonNode sent = RAZORPAY.requests("POST", "/v1/subscriptions").getFirst().json();
		assertThat(sent.path("quantity").asInt()).isEqualTo(7);
		assertThat(sent.path("notes").path("businessId").asString()).isEqualTo(business(owner).id());
		assertThat(business(owner).planCode()).isEqualTo("business_free");
	}

	@Test
	void seatsBelowThoseInUseAndPersonalPlansAreRefused() {
		Session owner = ownerOf("business_pro", 5);
		member(owner, null);
		invite(owner, List.of(randomEmail()), null).expectStatus().isOk(); // a pending invite counts too
		problem(post(BILLING + "/subscription", owner, order("business_plus", 2)), 409, "not-enough-seats");
		post(BILLING + "/subscription", owner, order("personal_plus", 5)).expectStatus().isBadRequest();
		post(BILLING + "/subscription", owner, order("business_free", 5)).expectStatus().isBadRequest();
		assertThat(RAZORPAY.requests()).isEmpty();
	}

	@Test
	void activationGivesThePlanToTheBusinessAndEveryMember() {
		Session owner = ownerOf("business_free", 0);
		Session member = member(owner, null);
		String id = checkout(owner, "business_plus", 6);
		RAZORPAY.subscription(id, "active", inDays(30));
		post(BILLING + "/verify", owner, checkoutResult(id)).expectStatus().isOk()
			.expectBody().jsonPath("$.planCode").isEqualTo("business_plus").jsonPath("$.seats").isEqualTo(6)
			.jsonPath("$.status").isEqualTo("ACTIVE");
		event("subscription.activated", id, until(inDays(30)));
		assertThat(business(owner).planCode()).isEqualTo("business_plus");
		assertThat(business(owner).seats()).isEqualTo(6);
		assertThat(planOf(owner)).isEqualTo("business_plus");
		assertThat(planOf(member)).isEqualTo("business_plus");
		emailed(owner, "plan-activated");
		assertThat(sender().billingEmails()).filteredOn((owner.email() + " plan-activated")::equals).hasSize(1);
		problem(post(BILLING + "/subscription", owner, order("business_pro", 6)), 409, "already-subscribed");
	}

	@Test
	void theBillingPageShowsDetailsInvoicesAndTheUpdatePaymentLink() {
		Session owner = ownerOf("business_free", 0);
		Business b = business(owner);
		this.businesses.save(b.withBillingEmail("accounts@acme.example").withGstin("29ABCDE1234F1Z5")).block();
		String id = checkout(owner, "business_plus", 5);
		get(BILLING, owner).expectStatus().isOk().expectBody().jsonPath("$.updatePaymentUrl").isEmpty(); // nothing paid yet
		String paymentId = "pay_" + Ids.newId();
		BillingTestSupport.razorpay(this.client, "subscription.charged", id, until(inDays(30)),
				BillingTestSupport.payment(paymentId, id, "captured", 99500));
		get(BILLING, owner).expectStatus().isOk().expectBody()
			.jsonPath("$.billingEmail").isEqualTo("accounts@acme.example")
			.jsonPath("$.gstin").isEqualTo("29ABCDE1234F1Z5")
			.jsonPath("$.updatePaymentUrl").isEqualTo("https://rzp.test/s/" + id)
			.jsonPath("$.payments[0].id").isNotEmpty()
			.jsonPath("$.payments[0].invoiceUrl").isEqualTo("https://rzp.test/i/inv_" + paymentId);
		event("subscription.pending", id, Map.of());
		get(BILLING, owner).expectBody().jsonPath("$.updatePaymentUrl").isEqualTo("https://rzp.test/s/" + id);
		event("subscription.halted", id, Map.of());
		get(BILLING, owner).expectBody().jsonPath("$.updatePaymentUrl").isEmpty();
	}

	@Test
	void aRefundRequestWithoutASupportAddressIs503() {
		Session owner = ownerOf("business_free", 0);
		problem(post(BILLING + "/refund-request", owner, Map.of("paymentId", "x", "reason", "Bought too many seats")), 503,
				"email-unavailable");
		assertThat(audited(owner, "refund.request")).isZero();
	}

	@Test
	void moreSeatsApplyNowFewerAtCycleEnd() {
		Session owner = ownerOf("business_free", 0);
		member(owner, null);
		String id = subscribed(owner, "business_plus", 5);
		post(BILLING + "/seats", owner, Map.of("seats", 8)).expectStatus().isOk().expectBody().jsonPath("$.seats").isEqualTo(8);
		assertThat(patched(id).path("quantity").asInt()).isEqualTo(8);
		assertThat(patched(id).path("schedule_change_at").asString()).isEqualTo("now");
		assertThat(audited(owner, "seats.add")).isEqualTo(1);

		post(BILLING + "/seats", owner, Map.of("seats", 3)).expectStatus().isOk().expectBody().jsonPath("$.seats").isEqualTo(8);
		assertThat(patched(id).path("schedule_change_at").asString()).isEqualTo("cycle_end");
		assertThat(audited(owner, "seats.remove")).isEqualTo(1);
		event("subscription.updated", id, Map.of("plan_id", priceId("business_plus", "US", BillingPeriod.MONTHLY), "quantity", 3));
		assertThat(business(owner).seats()).isEqualTo(3);
		assertThat(subscription(id).seats()).isEqualTo(3);

		problem(post(BILLING + "/seats", owner, Map.of("seats", 1)), 409, "not-enough-seats");
	}

	@Test
	void onlyTheOwnerAndBillingMayUseBilling() {
		Session owner = ownerOf("business_pro", 5);
		Session billing = billing(owner);
		get(BILLING, billing).expectStatus().isOk();
		checkout(billing, "business_plus", 5);
		for (Session refused : List.of(member(owner, "ADMIN"), member(owner, null))) {
			problem(get(BILLING, refused), 403, "business-role-required");
			problem(post(BILLING + "/subscription", refused, order("business_plus", 5)), 403, "business-role-required");
			problem(post(BILLING + "/seats", refused, Map.of("seats", 9)), 403, "business-role-required");
			problem(post(BILLING + "/change", refused, Map.of("planCode", "business_pro", "period", "MONTHLY")), 403,
					"business-role-required");
			problem(post(BILLING + "/cancel", refused, Map.of()), 403, "business-role-required");
		}
	}

	@Test
	void changingToBusinessProReachesEveryMember() {
		Session owner = ownerOf("business_free", 0);
		Session member = member(owner, null);
		String id = subscribed(owner, "business_plus", 4);
		post(BILLING + "/change", owner, Map.of("planCode", "business_pro", "period", "MONTHLY")).expectStatus().isOk();
		assertThat(patched(id).path("plan_id").asString()).isEqualTo(priceId("business_pro", "US", BillingPeriod.MONTHLY));
		assertThat(patched(id).path("schedule_change_at").asString()).isEqualTo("now");
		assertThat(patched(id).path("quantity").asInt()).isEqualTo(4);
		event("subscription.updated", id, Map.of("plan_id", priceId("business_pro", "US", BillingPeriod.MONTHLY), "quantity", 4));
		assertThat(business(owner).planCode()).isEqualTo("business_pro");
		assertThat(planOf(member)).isEqualTo("business_pro");
		emailed(owner, "plan-changed");
		post(BILLING + "/change", owner, Map.of("planCode", "personal_pro", "period", "MONTHLY")).expectStatus().isBadRequest();
	}

	@Test
	void pendingIsGraceHaltedRestrictsAndAChargeRestores() {
		Session owner = ownerOf("business_free", 0);
		Session member = member(owner, null);
		String id = subscribed(owner, "business_plus", 4);
		event("subscription.pending", id, Map.of("charge_at", inDays(1).getEpochSecond()));
		assertThat(business(owner).status()).isEqualTo(Business.Status.GRACE);
		assertThat(planOf(member)).isEqualTo("business_plus");
		emailed(owner, "payment-failed");

		event("subscription.halted", id, Map.of());
		assertThat(business(owner).status()).isEqualTo(Business.Status.RESTRICTED);
		assertThat(business(owner).planCode()).isEqualTo("business_plus");
		assertThat(business(owner).seats()).isEqualTo(4);
		assertThat(planOf(owner)).isEqualTo(FREE);
		assertThat(planOf(member)).isEqualTo(FREE);
		post("/v1/licenses", member, Map.of()).expectStatus().isOk().expectBody().jsonPath("$.limits.devices").isEqualTo(1);

		event("subscription.charged", id, until(inDays(30)));
		assertThat(business(owner).status()).isEqualTo(Business.Status.ACTIVE);
		assertThat(planOf(member)).isEqualTo("business_plus");
	}

	@Test
	void aCancelledPlanEndsAfterThePaidPeriod() {
		Session owner = ownerOf("business_free", 0);
		Session member = member(owner, null);
		String id = subscribed(owner, "business_plus", 4);
		post(BILLING + "/cancel", owner, Map.of()).expectStatus().isOk().expectBody().jsonPath("$.cancelAtPeriodEnd").isEqualTo(true);
		emailed(owner, "subscription-cancelled");
		event("subscription.cancelled", id, until(inDays(5)));
		assertThat(business(owner).planCode()).isEqualTo("business_plus");
		periodEnd(this.mongo, id, inDays(-1));
		this.subscriptions.endExpiredPlans().block();
		assertThat(business(owner).planCode()).isEqualTo(FREE);
		assertThat(planOf(member)).isEqualTo(FREE);
		emailed(owner, "back-to-free");
	}

	@Test
	void theEndOfAReplacedHaltedSubscriptionLeavesTheNewPlanAlone() {
		Session owner = ownerOf("business_free", 0);
		String halted = subscribed(owner, "business_plus", 4);
		event("subscription.halted", halted, Map.of());
		String renewed = subscribed(owner, "business_plus", 4); // cancels the halted one first
		assertThat(subscription(halted).status()).isEqualTo(Status.CANCELLED);
		assertThat(business(owner).planCode()).isEqualTo("business_plus");

		periodEnd(this.mongo, halted, inDays(-1));
		this.subscriptions.endExpiredPlans().block();
		assertThat(subscription(renewed).status()).isEqualTo(Status.ACTIVE);
		assertThat(business(owner).planCode()).isEqualTo("business_plus");
	}

}
