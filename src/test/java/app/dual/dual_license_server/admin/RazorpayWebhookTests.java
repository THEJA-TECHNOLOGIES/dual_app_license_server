package app.dual.dual_license_server.admin;

import static app.dual.dual_license_server.billing.BillingTestSupport.RAZORPAY;
import static app.dual.dual_license_server.billing.BillingTestSupport.payment;
import static app.dual.dual_license_server.billing.BillingTestSupport.periodEnd;
import static app.dual.dual_license_server.billing.BillingTestSupport.razorpay;
import static app.dual.dual_license_server.billing.BillingTestSupport.razorpayEvent;
import static app.dual.dual_license_server.billing.BillingTestSupport.until;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import app.dual.dual_license_server.billing.BillingEvent;
import app.dual.dual_license_server.billing.BillingPeriod;
import app.dual.dual_license_server.billing.FakeHttpServer.Request;
import app.dual.dual_license_server.billing.Payment;
import app.dual.dual_license_server.billing.Subscription;
import app.dual.dual_license_server.billing.Subscription.Status;
import app.dual.dual_license_server.billing.WebhookService;
import app.dual.dual_license_server.business.Business;
import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.user.User;

/** Razorpay webhooks for Personal subscriptions, the hourly job, and cancels when an owner is deleted. */
class RazorpayWebhookTests extends BillingTestBase {

	@Autowired
	WebhookService webhooks;

	List<Payment> payments(String razorpayPaymentId) {
		return this.mongo.find(Query.query(Criteria.where("razorpayPaymentId").is(razorpayPaymentId)), Payment.class).collectList().block();
	}

	/** An ACTIVE subscription straight in the database. */
	Subscription inserted(Subscription.OwnerType ownerType, String ownerId, String planCode) {
		return this.mongo.insert(Subscription.builder()
			.id(Ids.newId())
			.ownerType(ownerType)
			.ownerId(ownerId)
			.source(Subscription.Source.RAZORPAY)
			.externalId("sub_" + Ids.newId())
			.planCode(planCode)
			.razorpayPlanId("plan_" + planCode + "_IN_MONTHLY")
			.period(BillingPeriod.MONTHLY)
			.region("IN")
			.seats(5)
			.status(Status.ACTIVE)
			.currentPeriodEnd(inDays(30))
			.createdAt(CLOCK.instant())
			.updatedAt(CLOCK.instant())
			.build()).block();
	}

	@Test
	void aWrongSignatureIs400AndStoresNothing() {
		String body = razorpayEvent("subscription.activated", "sub_x", Map.of(), null);
		String eventId = "evt_" + Ids.newId();
		problem(razorpay(this.client, eventId, body, "0".repeat(64)), 400, "invalid-payment-signature");
		problem(this.client.post().uri("/v1/webhooks/razorpay").header("X-Razorpay-Event-Id", eventId).bodyValue(body).exchange(), 400,
				"invalid-payment-signature");
		assertThat(stored(eventId)).isNull();
	}

	@Test
	void aChargeActivatesStoresThePaymentAndSendsOneReceipt() {
		AppUser user = personal();
		String id = checkout(user, "personal_plus");
		Instant end = inDays(30);
		String paymentId = "pay_" + Ids.newId();
		String body = razorpayEvent("subscription.charged", id, until(end), payment(paymentId, id, "captured", 5000));
		String eventId = "evt_" + Ids.newId();
		razorpay(this.client, eventId, body, null).expectStatus().isOk();
		assertThat(subscription(id).status()).isEqualTo(Status.ACTIVE);
		assertThat(subscription(id).currentPeriodEnd()).isEqualTo(end);
		assertThat(planOf(user)).isEqualTo("personal_plus");
		assertThat(stored(eventId).processedAt()).isNotNull();

		razorpay(this.client, eventId, body, null).expectStatus().isOk(); // the same event again
		razorpay(this.client, "evt_" + Ids.newId(), body, null).expectStatus().isOk(); // the same payment in another event
		assertThat(payments(paymentId)).singleElement().satisfies(p -> {
			assertThat(p.amount()).isEqualTo(5000);
			assertThat(p.currency()).isEqualTo("INR");
			assertThat(p.method()).isEqualTo("upi");
			assertThat(p.ownerId()).isEqualTo(user.userId());
		});
		emailed(user.email(), "plan-activated", 1);
		notEmailed(user.email(), "payment-failed");
		emailed(user.email(), "payment-receipt", 1);
	}

	@Test
	void aRepeatedEventIdIsNotProcessedAgain() {
		AppUser user = personal();
		String id = subscribed(user, "personal_plus");
		String body = razorpayEvent("subscription.halted", id, Map.of(), null);
		String eventId = "evt_" + Ids.newId();
		razorpay(this.client, eventId, body, null).expectStatus().isOk();
		event("subscription.charged", id, until(inDays(30)));
		razorpay(this.client, eventId, body, null).expectStatus().isOk();
		assertThat(subscription(id).status()).isEqualTo(Status.ACTIVE);
		assertThat(planOf(user)).isEqualTo("personal_plus");
	}

	@Test
	void pendingKeepsThePlanHaltedTakesItAndAChargeRestoresIt() {
		AppUser user = personal();
		String id = subscribed(user, "personal_plus");
		event("subscription.pending", id, Map.of("charge_at", inDays(1).getEpochSecond()));
		assertThat(subscription(id).status()).isEqualTo(Status.PENDING);
		assertThat(planOf(user)).isEqualTo("personal_plus");
		emailed(user.email(), "payment-failed", 1);

		event("subscription.halted", id, Map.of());
		assertThat(subscription(id).status()).isEqualTo(Status.HALTED);
		assertThat(planOf(user)).isEqualTo(FREE);
		emailed(user.email(), "back-to-free", 1);

		event("subscription.charged", id, until(inDays(30)));
		assertThat(subscription(id).status()).isEqualTo(Status.ACTIVE);
		assertThat(planOf(user)).isEqualTo("personal_plus");
	}

	@Test
	void aCancelledPlanEndsWithThePaidPeriodOnce() {
		AppUser user = personal();
		String id = subscribed(user, "personal_plus");
		event("subscription.cancelled", id, until(inDays(10)));
		assertThat(subscription(id).status()).isEqualTo(Status.CANCELLED);
		this.subscriptions.endExpiredPlans().block();
		assertThat(planOf(user)).isEqualTo("personal_plus");

		periodEnd(this.mongo, id, inDays(-1));
		this.subscriptions.endExpiredPlans().block();
		this.subscriptions.endExpiredPlans().block();
		assertThat(planOf(user)).isEqualTo(FREE);
		assertThat(subscription(id).planEndedAt()).isNotNull();
		emailed(user.email(), "back-to-free", 1);
	}

	@Test
	void aPlanCancelledOrCompletedAfterItsPeriodEndsAtOnce() {
		for (String type : List.of("subscription.cancelled", "subscription.completed")) {
			AppUser user = personal();
			String id = subscribed(user, "personal_pro");
			event(type, id, until(inDays(-1)));
			assertThat(planOf(user)).isEqualTo(FREE);
			emailed(user.email(), "back-to-free", 1);
		}
	}

	@Test
	void aFailedPaymentIsStoredWithoutAReceipt() {
		AppUser user = personal();
		String id = subscribed(user, "personal_plus");
		String paymentId = "pay_" + Ids.newId();
		razorpay(this.client, "payment.failed", id, Map.of(), payment(paymentId, id, "failed", 5000));
		assertThat(payments(paymentId)).singleElement().extracting(Payment::status).isEqualTo("failed");
		assertThat(planOf(user)).isEqualTo("personal_plus");
		notEmailed(user.email(), "payment-receipt");
	}

	@Test
	void aFailedEventIsKeptAndRetriedHourlyForThreeDays() {
		AppUser user = personal();
		String unknown = "sub_" + Ids.newId();
		String eventId = event("subscription.activated", unknown, until(inDays(30)));
		assertThat(stored(eventId).error()).contains("Unknown subscription");
		assertThat(stored(eventId).processedAt()).isNull();
		this.webhooks.retryFailed().block();
		assertThat(stored(eventId).error()).isNotNull();
		notEmailed(user.email(), "plan-activated");

		Subscription sub = inserted(Subscription.OwnerType.USER, user.userId(), "personal_plus");
		this.mongo.updateFirst(Query.query(Criteria.where("_id").is(sub.id())),
				new Update().set("externalId", unknown).set("status", Status.CREATED), Subscription.class).block();
		Query event = Query.query(Criteria.where("_id").is(eventId));
		this.mongo.updateFirst(event, new Update().set("receivedAt", CLOCK.instant().minus(Duration.ofDays(4))), BillingEvent.class).block();
		this.webhooks.retryFailed().block();
		assertThat(planOf(user)).isEqualTo(FREE);

		this.mongo.updateFirst(event, new Update().set("receivedAt", CLOCK.instant().minus(Duration.ofDays(2))), BillingEvent.class).block();
		this.webhooks.retryFailed().block();
		this.webhooks.retryFailed().block();
		assertThat(planOf(user)).isEqualTo("personal_plus");
		assertThat(stored(eventId).error()).isNull();
		assertThat(stored(eventId).processedAt()).isNotNull();
		emailed(user.email(), "plan-activated", 1);
	}

	@Test
	void deletingAUserCancelsAtOnce() {
		AppUser user = personal();
		String id = subscribed(user, "personal_plus");
		deleteAccount(user).expectStatus().isNoContent();
		List<Request> cancels = RAZORPAY.requests("POST", id + "/cancel");
		assertThat(cancels).singleElement().satisfies(r -> assertThat(r.json().path("cancel_at_cycle_end").asInt(-1)).isZero());
		assertThat(subscription(id).status()).isEqualTo(Status.CANCELLED);
		assertThat(subscription(id).cancelRetryAt()).isNull();
		notEmailed(user.email(), "subscription-cancelled");
	}

	@Test
	void aFailedCancelDoesNotStopTheDeleteAndIsRetriedHourly() {
		AppUser user = personal();
		String id = subscribed(user, "personal_plus");
		RAZORPAY.fail("POST", id + "/cancel", 500, "Server error");
		deleteAccount(user).expectStatus().isNoContent();
		assertThat(user(user).status()).isEqualTo(User.Status.DELETED);
		assertThat(subscription(id).cancelRetryAt()).isNotNull();

		RAZORPAY.subscription(id, "active", null);
		this.subscriptions.retryCancels().block();
		assertThat(subscription(id).cancelRetryAt()).isNotNull();
		RAZORPAY.recover();
		this.subscriptions.retryCancels().block();
		assertThat(subscription(id).cancelRetryAt()).isNull();
	}

	@Test
	void aCancelRazorpayAlreadyMadeCountsAsDone() {
		AppUser user = personal();
		String id = subscribed(user, "personal_plus");
		RAZORPAY.fail("POST", id + "/cancel", 400, "Subscription is not cancellable in cancelled status.");
		deleteAccount(user).expectStatus().isNoContent();
		RAZORPAY.subscription(id, "cancelled", null);
		this.subscriptions.retryCancels().block();
		assertThat(subscription(id).cancelRetryAt()).isNull();
	}

	@Test
	void deletingABusinessCancelsAtOnceAndAFailureDoesNotStopIt() {
		Signed owner = signedIn(StaffRole.OWNER);
		for (boolean razorpayDown : new boolean[] { false, true }) {
			String businessId = user(businessOwner()).businessId();
			Subscription sub = inserted(Subscription.OwnerType.BUSINESS, businessId, "business_plus");
			if (razorpayDown) {
				RAZORPAY.fail("POST", "/cancel", 500, "Server error");
			}
			Map<String, Object> body = new HashMap<>(stepUp(nextCode(owner.secret())));
			body.put("confirmName", this.mongo.findById(businessId, Business.class).block().name());
			delete("/admin/v1/businesses/" + businessId, owner, body).expectStatus().is2xxSuccessful();
			assertThat(this.mongo.findById(businessId, Business.class).block().status()).isEqualTo(Business.Status.DELETED);
			assertThat(RAZORPAY.requests("POST", sub.externalId() + "/cancel")).hasSize(1);
			assertThat(subscription(sub.externalId()).status()).isEqualTo(Status.CANCELLED);
			assertThat(subscription(sub.externalId()).cancelRetryAt() != null).isEqualTo(razorpayDown);
		}
	}

}
