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
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.JsonNode;

import app.dual.dual_license_server.billing.BillingPeriod;
import app.dual.dual_license_server.billing.BillingTestSupport;
import app.dual.dual_license_server.billing.Payment;
import app.dual.dual_license_server.billing.Plan;
import app.dual.dual_license_server.billing.PlanCatalog;
import app.dual.dual_license_server.billing.PlanPrice;
import app.dual.dual_license_server.billing.Subscription;
import app.dual.dual_license_server.billing.Subscription.Status;
import app.dual.dual_license_server.billing.SubscriptionService;
import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.common.PlanProperties;
import app.dual.dual_license_server.user.User;

/** Business plans through Razorpay: per-seat checkout, seats, plan changes and what payment trouble does. */
class BusinessBillingTests extends BusinessTestBase {

	static final String BILLING = "/v1/business/billing";

	/** What a RESTRICTED or lapsed Business gets in tests: the old codes are seeded too and sort first. */
	static final String FREE = "business-free";

	@Autowired
	SubscriptionService subscriptions;

	@Autowired
	PlanCatalog catalog;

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
	void checkoutUsesTheCountryCodesPrice() {
		assertThat(chargedPrice(null, null)).isEqualTo(priceId("business_plus", "US", BillingPeriod.MONTHLY));
		assertThat(chargedPrice("India", "IN")).isEqualTo(priceId("business_plus", "IN", BillingPeriod.MONTHLY));
		// Documents from before countryCode: the country text names it.
		assertThat(chargedPrice("India", null)).isEqualTo(priceId("business_plus", "IN", BillingPeriod.MONTHLY));
		assertThat(chargedPrice("IN", null)).isEqualTo(priceId("business_plus", "IN", BillingPeriod.MONTHLY));
		// No German price: the US one.
		assertThat(chargedPrice("Germany", "DE")).isEqualTo(priceId("business_plus", "US", BillingPeriod.MONTHLY));
	}

	/** The Razorpay plan a new Business stored with this country is charged. */
	String chargedPrice(String country, String countryCode) {
		Session owner = ownerOf("business_free", 0);
		this.businesses.save(business(owner).withCountry(country).withCountryCode(countryCode)).block();
		RAZORPAY.reset();
		checkout(owner, "business_plus", 1);
		return RAZORPAY.requests("POST", "/v1/subscriptions").getFirst().json().path("plan_id").asString();
	}

	@Test
	void ownerSetsTheCountryByCodeOrName() {
		Session owner = ownerOf("business_free", 0);
		patch("/v1/business", owner, Map.of("countryCode", "in", "country", "Ignored")).expectStatus().isOk()
			.expectBody().jsonPath("$.country").isEqualTo("India").jsonPath("$.countryCode").isEqualTo("IN");
		patch("/v1/business", owner, Map.of("country", "germany")).expectStatus().isOk()
			.expectBody().jsonPath("$.country").isEqualTo("germany").jsonPath("$.countryCode").isEqualTo("DE");
		patch("/v1/business", owner, Map.of("country", "Nowhere")).expectStatus().isOk()
			.expectBody().jsonPath("$.country").isEqualTo("Nowhere").jsonPath("$.countryCode").isEmpty();
		patch("/v1/business", owner, Map.of("countryCode", "ZZ")).expectStatus().isBadRequest()
			.expectBody().jsonPath("$.errors[0].field").isEqualTo("countryCode")
			.jsonPath("$.errors[0].message").isEqualTo("must be an ISO 3166-1 alpha-2 code");
	}

	@Test
	void seatsBelowThoseInUseAndPersonalPlansAreRefused() {
		Session owner = ownerOf("business_pro", 5);
		member(owner, null);
		invite(owner, List.of(randomEmail()), null).expectStatus().isOk(); // a pending invite counts too
		seatsRefused(post(BILLING + "/subscription", owner, order("business_plus", 2)), 3);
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

		seatsRefused(post(BILLING + "/seats", owner, Map.of("seats", 1)), 2);
	}

	static void seatsRefused(WebTestClient.ResponseSpec response, int minimum) {
		response.expectStatus().isBadRequest().expectBody().jsonPath("$.errors[0].field").isEqualTo("seats")
			.jsonPath("$.errors[0].message").isEqualTo("must be at least " + minimum);
	}

	@Test
	void aPaidPlansIncludedSeatsAreItsMinimum() {
		String plan = "business_minimum";
		this.mongo.save(new Plan(plan, User.Edition.BUSINESS, "Minimum", new PlanProperties.Plan(-1, -1, true, true, false, 4, 10, 3),
				true, 1, null, true, Instant.EPOCH, "test")).block();
		String price = priceId(plan, "US", BillingPeriod.MONTHLY);
		this.mongo.save(new PlanPrice(price, plan, "US", BillingPeriod.MONTHLY, "INR", 100, price, true, Instant.EPOCH, "test")).block();
		this.catalog.reload().block();

		Session owner = ownerOf("business_free", 0);
		get("/v1/business", owner).expectBody().jsonPath("$.limits.includedSeats").isEqualTo(2).jsonPath("$.seats.total").isEqualTo(2);
		seatsRefused(post(BILLING + "/subscription", owner, order(plan, 2)), 3);
		subscribed(owner, plan, 5);
		// Bought seats count above the minimum.
		get("/v1/business", owner).expectBody().jsonPath("$.limits.includedSeats").isEqualTo(3).jsonPath("$.seats.total").isEqualTo(5);
		seatsRefused(post(BILLING + "/seats", owner, Map.of("seats", 2)), 3);
		post(BILLING + "/seats", owner, Map.of("seats", 3)).expectStatus().isOk();
		// Back on a free plan the seats once bought don't count.
		this.businesses.save(business(owner).withPlanCode("business_free")).block();
		get("/v1/business", owner).expectBody().jsonPath("$.seats.total").isEqualTo(2);

		Session small = ownerOf("business_free", 0);
		String id = subscribed(small, "business_plus", 2);
		Map<String, Object> change = Map.of("planCode", plan, "period", "MONTHLY");
		seatsRefused(post(BILLING + "/change", small, change), 3);
		assertThat(RAZORPAY.requests("PATCH", id)).isEmpty();
		post(BILLING + "/seats", small, Map.of("seats", 3)).expectStatus().isOk();
		post(BILLING + "/change", small, change).expectStatus().isOk();
		assertThat(patched(id).path("plan_id").asString()).isEqualTo(price);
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

	/** A plan paid by UPI: checkout and a first charge of the period that ends in 15 days. */
	String upiSubscribed(Session owner, int seats) {
		String id = checkout(owner, "business_plus", seats);
		BillingTestSupport.razorpay(this.client, "subscription.charged", id, until(inDays(15)),
				BillingTestSupport.payment("pay_" + Ids.newId(), id, "captured", seats * 19900L));
		RAZORPAY.reset();
		return id;
	}

	/** Asks for {@code seats} and returns the replacement's Razorpay id. */
	String approvalFor(Session owner, int seats) {
		String body = post(BILLING + "/seats", owner, Map.of("seats", seats)).expectStatus().isOk().expectBody(String.class).returnResult()
			.getResponseBody();
		assertThat((String) JsonPath.read(body, "$.result")).isEqualTo("APPROVAL_NEEDED");
		assertThat((Integer) JsonPath.read(body, "$.checkout.quantity")).isEqualTo(seats);
		return JsonPath.read(body, "$.checkout.subscriptionId");
	}

	/** Approves in Checkout, which charged {@code topUp} (0 for none). */
	WebTestClient.ResponseSpec approve(Session owner, String replacement, long topUp) {
		Map<String, Object> result = checkoutResult(replacement);
		if (topUp > 0) {
			RAZORPAY.payment(BillingTestSupport.payment((String) result.get("razorpayPaymentId"), replacement, "captured", topUp));
		}
		return post(BILLING + "/verify", owner, result);
	}

	List<Payment> topUps(String replacement) {
		return this.mongo.find(Query.query(Criteria.where("subscriptionId").is(subscription(replacement).id()).and("kind").is("SEAT_TOPUP")),
				Payment.class).collectList().block();
	}

	int cancelAtCycleEnd(String subscriptionId) {
		return RAZORPAY.requests("POST", subscriptionId + "/cancel").getLast().json().path("cancel_at_cycle_end").asInt(-1);
	}

	long emails(Session s, String template) {
		return sender().billingEmails().stream().filter((s.email() + " " + template)::equals).count();
	}

	@Test
	void moreSeatsByUpiApplyOnceTheUpfrontAmountIsApproved() {
		Session owner = ownerOf("business_free", 0);
		String old = upiSubscribed(owner, 5);
		String replacement = approvalFor(owner, 7);
		JsonNode sent = RAZORPAY.requests("POST", "/v1/subscriptions").getFirst().json();
		Instant start = subscription(old).currentPeriodEnd();
		assertThat(sent.path("plan_id").asString()).isEqualTo(priceId("business_plus", "US", BillingPeriod.MONTHLY));
		assertThat(sent.path("quantity").asInt()).isEqualTo(7);
		assertThat(sent.path("total_count").asInt()).isEqualTo(120);
		assertThat(sent.path("start_at").asLong()).isEqualTo(start.getEpochSecond());
		assertThat(sent.path("notes").path("replaces").asString()).isEqualTo(old);
		long upfront = sent.path("addons").path(0).path("item").path("amount").asLong();
		// About half the period is left for 2 seats of 199 rupees.
		assertThat(upfront % 100).isZero();
		assertThat(upfront).isBetween(18_000L, 22_000L);
		assertThat(sent.path("addons").path(0).path("item").path("name").asString()).startsWith("Extra seats until ");

		// Nothing changes before the approval.
		assertThat(business(owner).seats()).isEqualTo(5);
		assertThat(RAZORPAY.requests("PATCH", old)).isEmpty();
		assertThat(RAZORPAY.requests("POST", old + "/cancel")).isEmpty();
		get(BILLING, owner).expectBody().jsonPath("$.pendingApproval").isEqualTo(true).jsonPath("$.pendingSeats").isEqualTo(7)
			.jsonPath("$.seats").isEqualTo(5).jsonPath("$.status").isEqualTo("ACTIVE");

		approve(owner, replacement, upfront).expectStatus().isOk().expectBody().jsonPath("$.seats").isEqualTo(7)
			.jsonPath("$.status").isEqualTo("AUTHENTICATED").jsonPath("$.pendingApproval").isEqualTo(false)
			.jsonPath("$.pendingSeats").isEmpty().jsonPath("$.payments[?(@.kind == 'SEAT_TOPUP')].amount").isEqualTo((int) upfront);
		assertThat(cancelAtCycleEnd(old)).isEqualTo(1);
		assertThat(subscription(old).cancelRetryAt()).isNull();
		// The webhook repeats what verify did.
		String paymentId = topUps(replacement).getFirst().razorpayPaymentId();
		BillingTestSupport.razorpay(this.client, "subscription.authenticated", replacement, Map.of(),
				BillingTestSupport.payment(paymentId, replacement, "captured", upfront));
		assertThat(topUps(replacement)).hasSize(1);
		assertThat(RAZORPAY.requests("POST", old + "/cancel")).hasSize(1);
		assertThat(audited(owner, "seats.add")).isEqualTo(1);

		// The old one ends, then the replacement's first charge is a normal renewal.
		periodEnd(this.mongo, old, inDays(-1));
		event("subscription.cancelled", old, until(inDays(-1)));
		this.subscriptions.endExpiredPlans().block();
		assertThat(business(owner).planCode()).isEqualTo("business_plus");
		assertThat(business(owner).seats()).isEqualTo(7);
		BillingTestSupport.razorpay(this.client, "subscription.charged", replacement,
				Map.of("current_end", inDays(45).getEpochSecond(), "quantity", 7),
				BillingTestSupport.payment("pay_" + Ids.newId(), replacement, "captured", 7 * 19900));
		assertThat(subscription(replacement).status()).isEqualTo(Status.ACTIVE);
		assertThat(business(owner).seats()).isEqualTo(7);
		assertThat(topUps(replacement)).hasSize(1);
		emailed(owner, "payment-receipt");
		BillingTestSupport.settle();
		assertThat(emails(owner, "back-to-free")).isZero();
		assertThat(emails(owner, "subscription-cancelled")).isZero();
		assertThat(emails(owner, "plan-activated")).isEqualTo(1);
	}

	@Test
	void fewerSeatsByUpiApplyAtTheReplacementsFirstCharge() {
		Session owner = ownerOf("business_free", 0);
		String old = upiSubscribed(owner, 5);
		String replacement = approvalFor(owner, 3);
		assertThat(RAZORPAY.requests("POST", "/v1/subscriptions").getFirst().json().has("addons")).isFalse();
		approve(owner, replacement, 0).expectStatus().isOk().expectBody().jsonPath("$.seats").isEqualTo(5)
			.jsonPath("$.scheduledSeats").isEqualTo(3).jsonPath("$.scheduledAt").isEqualTo(subscription(old).currentPeriodEnd().toString());
		assertThat(cancelAtCycleEnd(old)).isEqualTo(1);
		assertThat(topUps(replacement)).isEmpty();
		// Asking for the same again changes nothing.
		post(BILLING + "/seats", owner, Map.of("seats", 3)).expectStatus().isOk().expectBody().jsonPath("$.result").isEqualTo("SCHEDULED");

		event("subscription.charged", replacement, Map.of("current_end", inDays(45).getEpochSecond(), "quantity", 3));
		assertThat(business(owner).seats()).isEqualTo(3);
		assertThat(subscription(replacement).seats()).isEqualTo(3);
		get(BILLING, owner).expectBody().jsonPath("$.scheduledSeats").isEmpty().jsonPath("$.scheduledAt").isEmpty();
	}

	@Test
	void fewerSeatsByCardApplyAtTheRenewalAndCanBeUndone() {
		Session owner = ownerOf("business_free", 0);
		String id = subscribed(owner, "business_plus", 5);
		post(BILLING + "/seats", owner, Map.of("seats", 3)).expectStatus().isOk().expectBody().jsonPath("$.result").isEqualTo("SCHEDULED")
			.jsonPath("$.scheduledSeats").isEqualTo(3).jsonPath("$.scheduledAt").isNotEmpty();
		post(BILLING + "/seats", owner, Map.of("seats", 5)).expectStatus().isOk().expectBody().jsonPath("$.result").isEqualTo("APPLIED");
		assertThat(RAZORPAY.requests("POST", id + "/cancel_scheduled_changes")).hasSize(1);
		assertThat(subscription(id).scheduledSeats()).isNull();

		post(BILLING + "/seats", owner, Map.of("seats", 3)).expectStatus().isOk();
		assertThat(business(owner).seats()).isEqualTo(5);
		event("subscription.charged", id, Map.of("current_end", inDays(60).getEpochSecond(), "quantity", 3));
		assertThat(business(owner).seats()).isEqualTo(3);
		assertThat(subscription(id).scheduledSeats()).isNull();
	}

	@Test
	void onlyOneApprovalWaitsAndAnAbandonedOneExpiresAfterADay() {
		Session owner = ownerOf("business_free", 0);
		String old = upiSubscribed(owner, 5);
		String first = approvalFor(owner, 7);
		String second = approvalFor(owner, 8);
		assertThat(subscription(first).status()).isEqualTo(Status.EXPIRED);
		assertThat(cancelAtCycleEnd(first)).isZero();
		problem(approve(owner, first, 0), 409, "subscription-not-active");

		this.subscriptions.settleStaleReplacements().block();
		assertThat(subscription(second).status()).isEqualTo(Status.CREATED);
		this.mongo.updateFirst(Query.query(Criteria.where("externalId").is(second)),
				new Update().set("createdAt", Instant.now().minus(Duration.ofHours(25))), Subscription.class).block();
		this.subscriptions.settleStaleReplacements().block();
		assertThat(subscription(second).status()).isEqualTo(Status.EXPIRED);
		event("subscription.cancelled", second, Map.of());
		assertThat(subscription(second).status()).isEqualTo(Status.EXPIRED);
		assertThat(subscription(old).cancelAtPeriodEnd()).isFalse();
		get(BILLING, owner).expectBody().jsonPath("$.seats").isEqualTo(5).jsonPath("$.status").isEqualTo("ACTIVE")
			.jsonPath("$.pendingApproval").isEqualTo(false).jsonPath("$.pendingSeats").isEmpty();
	}

	@Test
	void anApprovalKnownOnlyFromTheWebhookOrTheHourlyJobCounts() {
		Session owner = ownerOf("business_free", 0);
		upiSubscribed(owner, 5);
		String replacement = approvalFor(owner, 7);
		RAZORPAY.payment(BillingTestSupport.payment("pay_" + Ids.newId(), replacement, "captured", 20000));
		event("subscription.authenticated", replacement, Map.of()); // without a payment: read from the invoices
		assertThat(business(owner).seats()).isEqualTo(7);
		assertThat(topUps(replacement)).hasSize(1);

		String next = approvalFor(owner, 9);
		RAZORPAY.payment(BillingTestSupport.payment("pay_" + Ids.newId(), next, "captured", 20000));
		RAZORPAY.subscription(next, "authenticated", null);
		this.mongo.updateFirst(Query.query(Criteria.where("externalId").is(next)),
				new Update().set("createdAt", Instant.now().minus(Duration.ofHours(25))), Subscription.class).block();
		this.subscriptions.settleStaleReplacements().block();
		assertThat(business(owner).seats()).isEqualTo(9);
		assertThat(topUps(next)).hasSize(1);
		assertThat(cancelAtCycleEnd(replacement)).isZero(); // it never started, so there is no cycle to wait for
	}

	@Test
	void aFailedCancelOfTheReplacedSubscriptionIsRetriedAtCycleEnd() {
		Session owner = ownerOf("business_free", 0);
		String old = upiSubscribed(owner, 5);
		String replacement = approvalFor(owner, 7);
		RAZORPAY.fail("POST", old + "/cancel", 500, "Server error");
		approve(owner, replacement, 20000).expectStatus().isOk().expectBody().jsonPath("$.seats").isEqualTo(7);
		assertThat(subscription(old).cancelRetryAt()).isNotNull();
		RAZORPAY.recover();
		this.subscriptions.retryCancels().block();
		assertThat(cancelAtCycleEnd(old)).isEqualTo(1);
		assertThat(subscription(old).cancelRetryAt()).isNull();
	}

	@Test
	void cancellingAnApprovedReplacementKeepsThePlanUntilThePaidPeriodEnds() {
		Session owner = ownerOf("business_free", 0);
		String old = upiSubscribed(owner, 5);
		String replacement = approvalFor(owner, 7);
		approve(owner, replacement, 20000).expectStatus().isOk();
		post(BILLING + "/cancel", owner, Map.of()).expectStatus().isOk().expectBody().jsonPath("$.cancelAtPeriodEnd").isEqualTo(true)
			.jsonPath("$.seats").isEqualTo(7);
		assertThat(cancelAtCycleEnd(replacement)).isZero();
		event("subscription.cancelled", replacement, Map.of());
		assertThat(business(owner).planCode()).isEqualTo("business_plus");

		periodEnd(this.mongo, old, inDays(-1));
		periodEnd(this.mongo, replacement, inDays(-1));
		event("subscription.cancelled", old, until(inDays(-1)));
		this.subscriptions.endExpiredPlans().block();
		assertThat(business(owner).planCode()).isEqualTo(FREE);
		emailed(owner, "back-to-free");
		BillingTestSupport.settle();
		assertThat(emails(owner, "back-to-free")).isEqualTo(1);
		assertThat(emails(owner, "subscription-cancelled")).isEqualTo(1);
	}

	@Test
	void seatsPaidByUpiCantChangeWhileAPaymentIsFailing() {
		Session owner = ownerOf("business_free", 0);
		String id = upiSubscribed(owner, 5);
		event("subscription.pending", id, Map.of());
		problem(post(BILLING + "/seats", owner, Map.of("seats", 7)), 409, "subscription-not-active");
		assertThat(RAZORPAY.requests("POST", "/v1/subscriptions")).isEmpty();
	}

}
