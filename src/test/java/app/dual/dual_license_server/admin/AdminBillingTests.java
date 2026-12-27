package app.dual.dual_license_server.admin;

import static app.dual.dual_license_server.billing.BillingTestSupport.RAZORPAY;
import static app.dual.dual_license_server.billing.BillingTestSupport.payment;
import static app.dual.dual_license_server.billing.BillingTestSupport.razorpay;
import static app.dual.dual_license_server.billing.BillingTestSupport.razorpayEvent;
import static app.dual.dual_license_server.billing.BillingTestSupport.refundEvent;
import static app.dual.dual_license_server.billing.BillingTestSupport.settle;
import static app.dual.dual_license_server.billing.BillingTestSupport.until;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.JsonNode;

import app.dual.dual_license_server.billing.BillingEvent;
import app.dual.dual_license_server.billing.Payment;
import app.dual.dual_license_server.billing.Refund;
import app.dual.dual_license_server.billing.Subscription;
import app.dual.dual_license_server.business.AuditEvent;
import app.dual.dual_license_server.common.Ids;

/** Theja Admin money: refunds and their webhooks, lists, CSV, billing events and invoice links. */
class AdminBillingTests extends BillingTestBase {

	/** A Personal user's captured charge of ₹149. */
	record Charge(AppUser user, String subscriptionId, Payment payment) {
	}

	Charge charged() {
		AppUser user = personal();
		String id = subscribed(user, "personal_pro");
		String paymentId = "pay_" + Ids.newId();
		razorpay(this.client, "subscription.charged", id, until(inDays(30)), payment(paymentId, id, "captured", 14900));
		emailed(user.email(), "payment-receipt", 1);
		RAZORPAY.reset();
		return new Charge(user, id, paid(paymentId));
	}

	Payment paid(String razorpayPaymentId) {
		return this.mongo.findOne(Query.query(Criteria.where("razorpayPaymentId").is(razorpayPaymentId)), Payment.class).block();
	}

	WebTestClient.ResponseSpec refund(Signed staff, Charge charge, Object amount) {
		Map<String, Object> body = new HashMap<>(stepUp(nextCode(staff.secret())));
		if (amount != null) {
			body.put("amount", amount);
		}
		return post("/admin/v1/payments/" + charge.payment().id() + "/refund", staff, body);
	}

	List<Refund> refunds(Charge charge) {
		return this.mongo.find(Query.query(Criteria.where("paymentId").is(charge.payment().id())), Refund.class).collectList().block();
	}

	long audits(String action, String targetId) {
		return this.mongo.count(Query.query(Criteria.where("action").is(action).and("targetId").is(targetId)), AuditEvent.class).block();
	}

	void refundWebhook(String type, String refundId, Charge charge, long amount) {
		razorpay(this.client, "evt_" + Ids.newId(), refundEvent(type, refundId, charge.payment().razorpayPaymentId(), amount), null)
			.expectStatus().isOk();
	}

	@Test
	void partialThenTheRestIsRefundedAndTheUserEmailedOnce() {
		Signed finance = signedIn(StaffRole.FINANCE);
		Charge charge = charged();
		String first = body(refund(finance, charge, 50));
		assertThat((Integer) JsonPath.read(first, "$.amount")).isEqualTo(5000);
		assertThat((String) JsonPath.read(first, "$.status")).isEqualTo("PENDING");
		assertThat((String) JsonPath.read(first, "$.staffId")).isEqualTo(finance.staffId());
		// A partial refund leaves the subscription and plan.
		assertThat((Boolean) JsonPath.read(first, "$.planEnded")).isFalse();
		assertThat(subscription(charge.subscriptionId()).status()).isEqualTo(Subscription.Status.ACTIVE);
		assertThat(planOf(charge.user())).isEqualTo("personal_pro");
		JsonNode sent = RAZORPAY.requests("POST", "/v1/payments/" + charge.payment().razorpayPaymentId() + "/refund").getFirst().json();
		assertThat(sent.path("amount").asLong()).isEqualTo(5000);
		assertThat(sent.path("notes").path("refundBy").asString()).isEqualTo(finance.staffId());
		assertThat(sent.path("notes").path("reason").asString()).isEqualTo("Support ticket 4821");

		refund(finance, charge, 100).expectStatus().isBadRequest().expectBody().jsonPath("$.errors[0].field").isEqualTo("amount");
		String rest = body(refund(finance, charge, null));
		assertThat((Integer) JsonPath.read(rest, "$.amount")).isEqualTo(9900);
		assertThat((Boolean) JsonPath.read(rest, "$.planEnded")).isTrue();
		assertThat((Boolean) JsonPath.read(rest, "$.razorpayCancelPending")).isFalse();
		problem(refund(finance, charge, null), 409, "payment-not-refundable");
		assertThat(RAZORPAY.requests("POST", "/refund")).hasSize(2);
		assertThat(audits("payment.refund", charge.payment().id())).isEqualTo(2);

		String refundId = JsonPath.read(first, "$.razorpayRefundId");
		refundWebhook("refund.processed", refundId, charge, 5000);
		refundWebhook("refund.processed", refundId, charge, 5000);
		emailed(charge.user().email(), "refund-processed", 1);
		get("/admin/v1/payments/" + charge.payment().id() + "/refunds", signedIn(StaffRole.VIEWER)).expectStatus().isOk().expectBody()
			.jsonPath("$.length()").isEqualTo(2)
			.jsonPath("$[0].status").isEqualTo("PENDING")
			.jsonPath("$[1].status").isEqualTo("PROCESSED")
			.jsonPath("$[1].reason").isEqualTo("Support ticket 4821");
		// Fully refunded: cancelled at once and back to free, once, also when the webhook follows.
		assertThat(RAZORPAY.requests("POST", charge.subscriptionId() + "/cancel")).singleElement()
			.satisfies(r -> assertThat(r.json().path("cancel_at_cycle_end").asInt(-1)).isZero());
		event("subscription.cancelled", charge.subscriptionId(), until(inDays(0)));
		assertThat(subscription(charge.subscriptionId()).status()).isEqualTo(Subscription.Status.CANCELLED);
		assertThat(planOf(charge.user())).isEqualTo(FREE);
		settle();
		emailed(charge.user().email(), "back-to-free", 1);
	}

	@Test
	void aFullRefundOfAnOlderChargeKeepsThePlan() {
		Signed owner = signedIn(StaffRole.OWNER);
		Charge charge = charged();
		Map<String, Object> next = new HashMap<>(payment("pay_" + Ids.newId(), charge.subscriptionId(), "captured", 14900));
		next.put("created_at", charge.payment().paidAt().plusSeconds(60).getEpochSecond());
		razorpay(this.client, "subscription.charged", charge.subscriptionId(), until(inDays(60)), next);
		RAZORPAY.reset();
		assertThat((Boolean) JsonPath.read(body(refund(owner, charge, null)), "$.planEnded")).isFalse();
		assertThat(RAZORPAY.requests("POST", "/cancel")).isEmpty();
		assertThat(subscription(charge.subscriptionId()).status()).isEqualTo(Subscription.Status.ACTIVE);
		assertThat(planOf(charge.user())).isEqualTo("personal_pro");
	}

	@Test
	void aFullRefundEndsThePlanEvenWhenTheCancelFailsAndTheHourlyJobRetriesIt() {
		Signed owner = signedIn(StaffRole.OWNER);
		Charge charge = charged();
		RAZORPAY.fail("POST", "/cancel", 500, "Server error");
		String refunded = body(refund(owner, charge, null));
		assertThat((Boolean) JsonPath.read(refunded, "$.planEnded")).isTrue();
		assertThat((Boolean) JsonPath.read(refunded, "$.razorpayCancelPending")).isTrue();
		assertThat(refunds(charge)).hasSize(1);
		assertThat(planOf(charge.user())).isEqualTo(FREE);

		RAZORPAY.recover();
		this.subscriptions.retryCancels().block();
		assertThat(subscription(charge.subscriptionId()).cancelRetryAt()).isNull();
		get("/admin/v1/payments/" + charge.payment().id() + "/refunds", owner).expectStatus().isOk().expectBody()
			.jsonPath("$[0].planEnded").isEqualTo(true)
			.jsonPath("$[0].razorpayCancelPending").isEqualTo(false);
	}

	@Test
	void aRefundNeedsAMoneyRoleAStepUpAndWholeRupees() {
		Charge charge = charged();
		problem(refund(signedIn(StaffRole.SUPPORT), charge, null), 403, "admin-role-required");
		Signed owner = signedIn(StaffRole.OWNER);
		String uri = "/admin/v1/payments/" + charge.payment().id() + "/refund";
		problem(post(uri, owner, reason()), 401, "step-up-required");
		post(uri, owner, Map.of("totpCode", nextCode(owner.secret()))).expectStatus().isBadRequest();
		for (Object amount : new Object[] { 0, -5, 10.5 }) {
			refund(owner, charge, amount).expectStatus().isBadRequest().expectBody().jsonPath("$.errors[0].field").isEqualTo("amount");
		}
		problem(post("/admin/v1/payments/nope/refund", owner, stepUp(nextCode(owner.secret()))), 404, "payment-not-found");
		assertThat(RAZORPAY.requests()).isEmpty();
		assertThat(refunds(charge)).isEmpty();
	}

	@Test
	void whenRazorpayRefusesNothingIsStored() {
		Signed owner = signedIn(StaffRole.OWNER);
		Charge charge = charged();
		RAZORPAY.fail("POST", "/refund", 400, "The payment has been fully refunded already");
		problem(refund(owner, charge, null), 502, "payment-provider-error");
		assertThat(refunds(charge)).isEmpty();
		assertThat(audits("payment.refund", charge.payment().id())).isZero();
	}

	@Test
	void storePaymentsAndFailedPaymentsCantBeRefunded() {
		Signed owner = signedIn(StaffRole.OWNER);
		Charge charge = charged();
		Query payment = Query.query(Criteria.where("_id").is(charge.payment().id()));
		this.mongo.updateFirst(payment, new Update().set("status", "failed"), Payment.class).block();
		problem(refund(owner, charge, null), 409, "payment-not-refundable");
		this.mongo.updateFirst(Query.query(Criteria.where("externalId").is(charge.subscriptionId())),
				new Update().set("source", Subscription.Source.REVENUECAT), Subscription.class).block();
		problem(refund(owner, charge, null), 409, "store-refund-only");
	}

	@Test
	void aFailedRefundCanBeMadeAgainAndADashboardRefundIsRecorded() {
		Signed owner = signedIn(StaffRole.OWNER);
		Charge charge = charged();
		refundWebhook("refund.failed", JsonPath.read(body(refund(owner, charge, null)), "$.razorpayRefundId"), charge, 14900);
		assertThat(refunds(charge)).singleElement().satisfies(r -> assertThat(r.status()).isEqualTo(Refund.Status.FAILED));
		notEmailed(charge.user().email(), "refund-processed");
		// Staff sort it out: the plan stays ended.
		assertThat(planOf(charge.user())).isEqualTo(FREE);
		assertThat(audits("payment.refund-failed", charge.payment().id())).isEqualTo(1);
		get("/admin/v1/audit-events?action=payment.refund-failed&targetId=" + charge.payment().id(), owner).expectStatus().isOk()
			.expectBody().jsonPath("$.items[0].details.planEnded").isEqualTo(true);

		// Made in the Razorpay dashboard: known only from the webhook.
		refundWebhook("refund.processed", "rfnd_" + Ids.newId(), charge, 4900);
		emailed(charge.user().email(), "refund-processed", 1);
		assertThat((Integer) JsonPath.read(body(refund(owner, charge, null)), "$.amount")).isEqualTo(10000);
	}

	@Test
	void aBusinessRefundEmailsTheBillingEmail() {
		Signed owner = signedIn(StaffRole.OWNER);
		AppUser businessOwner = businessOwner();
		String businessId = JsonPath.read(body(get("/v1/business", businessOwner)), "$.id");
		String billingEmail = "accounts-" + Ids.newId() + "@acme.example";
		Map<String, Object> change = new HashMap<>(reason());
		change.put("billingEmail", billingEmail);
		patch("/admin/v1/businesses/" + businessId, owner, change).expectStatus().isOk();
		String sub = JsonPath.read(body(post("/v1/business/billing/subscription", businessOwner,
				Map.of("planCode", "business_plus", "period", "MONTHLY", "seats", 5))), "$.subscriptionId");
		String paymentId = "pay_" + Ids.newId();
		razorpay(this.client, "subscription.charged", sub, until(inDays(30)), payment(paymentId, sub, "captured", 99500));
		Charge charge = new Charge(businessOwner, sub, paid(paymentId));
		refundWebhook("refund.processed", JsonPath.read(body(refund(owner, charge, 100)), "$.razorpayRefundId"), charge, 10000);
		emailed(billingEmail, "refund-processed", 1);

		String list = body(get("/admin/v1/payments?ownerType=BUSINESS&ownerId=" + businessId, owner));
		assertThat((Integer) JsonPath.read(list, "$.total")).isEqualTo(1);
		assertThat((String) JsonPath.read(list, "$.items[0].owner.name")).startsWith("Acme ");
		assertThat((String) JsonPath.read(list, "$.items[0].owner.email")).isEqualTo(businessOwner.email());
		assertThat((Integer) JsonPath.read(list, "$.items[0].refundedAmount")).isEqualTo(10000);

		assertThat((Boolean) JsonPath.read(body(refund(owner, charge, null)), "$.planEnded")).isTrue();
		assertThat((String) JsonPath.read(body(get("/admin/v1/businesses/" + businessId, owner)), "$.planCode")).contains("free");
	}

	@Test
	void aSeatTopUpRefundKeepsThePlanAndThePeriodsChargeEndsItWithTheReplacement() {
		Signed owner = signedIn(StaffRole.OWNER);
		AppUser businessOwner = businessOwner();
		String businessId = JsonPath.read(body(get("/v1/business", businessOwner)), "$.id");
		String sub = JsonPath.read(body(post("/v1/business/billing/subscription", businessOwner,
				Map.of("planCode", "business_plus", "period", "MONTHLY", "seats", 5))), "$.subscriptionId");
		String paymentId = "pay_" + Ids.newId();
		razorpay(this.client, "subscription.charged", sub, until(inDays(15)), payment(paymentId, sub, "captured", 99500));
		String replacement = JsonPath.read(body(post("/v1/business/billing/seats", businessOwner, Map.of("seats", 7))),
				"$.checkout.subscriptionId");
		Map<String, Object> topUp = payment("pay_" + Ids.newId(), replacement, "captured", 20000);
		RAZORPAY.payment(topUp);
		razorpay(this.client, "subscription.authenticated", replacement, Map.of(), topUp);

		Charge extraSeats = new Charge(businessOwner, replacement, paid((String) topUp.get("id")));
		assertThat((Boolean) JsonPath.read(body(refund(owner, extraSeats, null)), "$.planEnded")).isFalse();
		assertThat(subscription(replacement).status()).isEqualTo(Subscription.Status.AUTHENTICATED);
		get("/v1/business/billing", businessOwner).expectBody().jsonPath("$.planCode").isEqualTo("business_plus")
			.jsonPath("$.seats").isEqualTo(7);
		String list = body(get("/admin/v1/payments?ownerType=BUSINESS&ownerId=" + businessId, owner));
		assertThat((List<String>) JsonPath.read(list, "$.items[*].kind")).containsExactlyInAnyOrder("SUBSCRIPTION", "SEAT_TOPUP");

		Charge period = new Charge(businessOwner, sub, paid(paymentId));
		assertThat((Boolean) JsonPath.read(body(refund(owner, period, null)), "$.planEnded")).isTrue();
		assertThat(subscription(sub).status()).isEqualTo(Subscription.Status.CANCELLED);
		assertThat(subscription(replacement).status()).isEqualTo(Subscription.Status.CANCELLED);
		assertThat((String) JsonPath.read(body(get("/admin/v1/businesses/" + businessId, owner)), "$.planCode")).contains("free");
		emailed(businessOwner.email(), "back-to-free", 1);
	}

	@Test
	void subscriptionsAndPaymentsAreListedAndExported() {
		Signed finance = signedIn(StaffRole.FINANCE);
		Signed viewer = signedIn(StaffRole.VIEWER);
		Charge charge = charged();
		String own = "ownerType=USER&ownerId=" + charge.user().userId();
		String subs = body(get("/admin/v1/subscriptions?source=RAZORPAY&status=ACTIVE&" + own, viewer));
		assertThat((Integer) JsonPath.read(subs, "$.total")).isEqualTo(1);
		assertThat((String) JsonPath.read(subs, "$.items[0].externalId")).isEqualTo(charge.subscriptionId());
		assertThat((String) JsonPath.read(subs, "$.items[0].owner.email")).isEqualTo(charge.user().email());
		assertThat((String) JsonPath.read(subs, "$.items[0].planCode")).isEqualTo("personal_pro");

		AppUser unpaid = personal();
		checkout(unpaid, "personal_plus");
		String unpaidSubs = "/admin/v1/subscriptions?ownerId=" + unpaid.userId();
		get(unpaidSubs, viewer).expectBody().jsonPath("$.total").isEqualTo(0);
		get(unpaidSubs + "&status=CREATED", viewer).expectBody().jsonPath("$.total").isEqualTo(1);
		get("/admin/v1/subscriptions?size=101", viewer).expectStatus().isBadRequest();

		String payments = body(get("/admin/v1/payments?status=captured&" + own, viewer));
		assertThat((String) JsonPath.read(payments, "$.items[0].invoiceUrl"))
			.isEqualTo("https://rzp.test/i/" + charge.payment().razorpayInvoiceId());
		assertThat((String) JsonPath.read(payments, "$.items[0].method")).isEqualTo("upi");
		Instant paidAt = charge.payment().paidAt();
		get("/admin/v1/payments?from=" + paidAt.plusSeconds(1) + "&" + own, viewer).expectBody().jsonPath("$.total").isEqualTo(0);
		get("/admin/v1/payments?to=" + paidAt + "&" + own, viewer).expectBody().jsonPath("$.total").isEqualTo(0);

		problem(get("/admin/v1/payments.csv?" + own, viewer), 403, "admin-role-required");
		String csv = body(get("/admin/v1/payments.csv?" + own, finance));
		assertThat(csv.split("\r\n")).hasSize(2);
		assertThat(csv).contains(charge.user().email()).contains(",149.00,0.00,INR,captured,upi,");
		assertThat(this.mongo.count(Query.query(Criteria.where("action").is("payments.export").and("actorUserId").is(finance.staffId())),
				AuditEvent.class).block()).isEqualTo(1);
	}

	@Test
	void aFailedEventIsListedAndRetried() {
		Signed finance = signedIn(StaffRole.FINANCE);
		Signed support = signedIn(StaffRole.SUPPORT);
		AppUser user = personal();
		String unknown = "sub_" + Ids.newId();
		String type = "subscription.activated";
		String eventId = event(type, unknown, until(inDays(30)));
		String uri = "/admin/v1/billing-events/" + eventId + "/retry";
		String listed = "/admin/v1/billing-events?source=RAZORPAY&failed=true&size=100&type=" + type;
		assertThat((List<?>) JsonPath.read(body(get(listed, finance)), "$.items[?(@.id == '" + eventId + "')].payload")).doesNotContainNull()
			.hasSize(1);
		assertThat((List<Object>) JsonPath.read(body(get(listed, support)), "$.items[?(@.id == '" + eventId + "')].payload"))
			.containsOnlyNulls();
		problem(post(uri, support, reason()), 403, "admin-role-required");
		post(uri, finance, reason()).expectStatus().isOk().expectBody().jsonPath("$.error").isNotEmpty().jsonPath("$.processedAt").isEmpty();

		String id = checkout(user, "personal_plus");
		this.mongo.updateFirst(Query.query(Criteria.where("externalId").is(id)), new Update().set("externalId", unknown),
				Subscription.class).block();
		post(uri, finance, reason()).expectStatus().isOk().expectBody().jsonPath("$.error").isEmpty().jsonPath("$.processedAt").isNotEmpty();
		assertThat(planOf(user)).isEqualTo("personal_plus");
		assertThat(audits("billing-event.retry", eventId)).isEqualTo(2);
		problem(post(uri, finance, reason()), 409, "billing-event-processed");
		problem(post("/admin/v1/billing-events/nope/retry", finance, reason()), 404, "billing-event-not-found");
	}

	@Test
	void aMissingInvoiceLinkIsFilledByTheHourlyJob() {
		AppUser user = personal();
		String id = subscribed(user, "personal_plus");
		RAZORPAY.fail("GET", "/v1/invoices/", 500, "down");
		String paymentId = "pay_" + Ids.newId();
		String eventId = "evt_" + Ids.newId();
		razorpay(this.client, eventId, razorpayEvent("subscription.charged", id, until(inDays(30)),
				payment(paymentId, id, "captured", 5000)), null).expectStatus().isOk();
		assertThat(this.mongo.findById(eventId, BillingEvent.class).block().error()).isNull();
		assertThat(paid(paymentId).invoiceUrl()).isNull();
		emailed(user.email(), "payment-receipt", 1);
		RAZORPAY.recover();
		this.subscriptions.fetchMissingInvoiceUrls().block();
		assertThat(paid(paymentId).invoiceUrl()).isEqualTo("https://rzp.test/i/inv_" + paymentId);
	}

}
