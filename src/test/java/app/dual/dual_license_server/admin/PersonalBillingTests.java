package app.dual.dual_license_server.admin;

import static app.dual.dual_license_server.billing.BillingTestSupport.KEY_ID;
import static app.dual.dual_license_server.billing.BillingTestSupport.RAZORPAY;
import static app.dual.dual_license_server.billing.BillingTestSupport.checkoutResult;
import static app.dual.dual_license_server.billing.BillingTestSupport.periodEnd;
import static app.dual.dual_license_server.billing.BillingTestSupport.priceId;
import static app.dual.dual_license_server.billing.BillingTestSupport.settle;
import static app.dual.dual_license_server.billing.BillingTestSupport.until;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.JsonNode;

import app.dual.dual_license_server.billing.BillingPeriod;
import app.dual.dual_license_server.billing.FakeHttpServer.Request;
import app.dual.dual_license_server.billing.Subscription;
import app.dual.dual_license_server.billing.Subscription.Status;
import app.dual.dual_license_server.common.Ids;

/** Personal plans through Razorpay: checkout, verify, cancel and change. */
class PersonalBillingTests extends BillingTestBase {

	static final String VERIFY = "/v1/billing/razorpay/verify";

	static final String CANCEL = "/v1/billing/razorpay/cancel";

	static final String CHANGE = "/v1/billing/razorpay/change";

	WebTestClient.ResponseSpec cancel(AppUser user) {
		return post(CANCEL, user, Map.of());
	}

	long subscriptionsOf(AppUser user) {
		return this.mongo.count(Query.query(Criteria.where("ownerId").is(user.userId())), Subscription.class).block();
	}

	@Test
	void checkoutCreatesTheRazorpaySubscription() {
		AppUser user = personal();
		post(CHECKOUT, user, plan("personal_plus", "MONTHLY")).expectStatus().isOk()
			.expectBody().jsonPath("$.keyId").isEqualTo(KEY_ID).jsonPath("$.amount").isEqualTo(5000)
			.jsonPath("$.currency").isEqualTo("INR").jsonPath("$.planName").isEqualTo("Personal Plus").jsonPath("$.quantity").isEqualTo(1);
		Request request = RAZORPAY.requests("POST", "/v1/subscriptions").getFirst();
		assertThat(request.authorization()).startsWith("Basic ");
		JsonNode sent = request.json();
		assertThat(sent.path("plan_id").asString()).isEqualTo(priceId("personal_plus", "IN", BillingPeriod.MONTHLY));
		assertThat(sent.path("total_count").asInt()).isEqualTo(120);
		assertThat(sent.has("quantity")).isFalse();
		assertThat(sent.path("notes").path("userId").asString()).isEqualTo(user.userId());
		assertThat(sent.path("notes").path("planCode").asString()).isEqualTo("personal_plus");
		assertThat(sent.path("notes").path("period").asString()).isEqualTo("MONTHLY");
		assertThat(sent.path("notes").path("region").asString()).isEqualTo("IN");
		assertThat(planOf(user)).isEqualTo(FREE);
		get("/v1/billing/subscription", user).expectStatus().isNoContent();

		// Nothing paid yet, so a second checkout is fine; yearly runs 10 cycles.
		post(CHECKOUT, user, plan("personal_pro", "YEARLY")).expectStatus().isOk();
		JsonNode yearly = RAZORPAY.requests("POST", "/v1/subscriptions").getLast().json();
		assertThat(yearly.path("plan_id").asString()).isEqualTo(priceId("personal_pro", "IN", BillingPeriod.YEARLY));
		assertThat(yearly.path("total_count").asInt()).isEqualTo(10);
	}

	@Test
	void wrongPlansAndBusinessUsersAreRefused() {
		AppUser user = personal();
		for (String code : List.of("business_plus", "personal_free", "personal_nope")) {
			post(CHECKOUT, user, plan(code, "MONTHLY")).expectStatus().isBadRequest();
		}
		problem(post(CHECKOUT, businessOwner(), plan("personal_plus", "MONTHLY")), 403, "personal-only");
		assertThat(RAZORPAY.requests()).isEmpty();
	}

	@Test
	void aRazorpayFailureAtCheckoutStoresNothing() {
		AppUser user = personal();
		RAZORPAY.fail("POST", "/v1/subscriptions", 500, "Server error");
		problem(post(CHECKOUT, user, plan("personal_plus", "MONTHLY")), 502, "payment-provider-error");
		RAZORPAY.reset();
		RAZORPAY.dropConnection("POST", "/v1/subscriptions");
		problem(post(CHECKOUT, user, plan("personal_plus", "MONTHLY")), 502, "payment-provider-error");
		assertThat(subscriptionsOf(user)).isZero();
	}

	@Test
	void aSecondSubscriptionIsRefusedWhileOneIsActiveOrPending() {
		AppUser user = personal();
		String id = subscribed(user, "personal_plus");
		problem(post(CHECKOUT, user, plan("personal_pro", "MONTHLY")), 409, "already-subscribed");
		event("subscription.pending", id, Map.of());
		problem(post(CHECKOUT, user, plan("personal_pro", "MONTHLY")), 409, "already-subscribed");
		assertThat(RAZORPAY.requests("POST", "/v1/subscriptions")).isEmpty();
	}

	@Test
	void aHaltedSubscriptionIsCancelledBeforeANewCheckout() {
		AppUser user = personal();
		String halted = subscribed(user, "personal_plus");
		event("subscription.halted", halted, Map.of());
		RAZORPAY.fail("POST", halted + "/cancel", 500, "Server error");
		problem(post(CHECKOUT, user, plan("personal_plus", "MONTHLY")), 502, "payment-provider-error");
		assertThat(subscription(halted).status()).isEqualTo(Status.HALTED);

		RAZORPAY.reset();
		checkout(user, "personal_plus");
		List<Request> sent = RAZORPAY.requests("POST", "/v1/subscriptions");
		assertThat(sent).extracting(Request::path).containsExactly("/v1/subscriptions/" + halted + "/cancel", "/v1/subscriptions");
		assertThat(sent.getFirst().json().path("cancel_at_cycle_end").asInt()).isZero();
		assertThat(subscription(halted).status()).isEqualTo(Status.CANCELLED);
	}

	@Test
	void verifyNeedsAGoodSignatureAndTheCallersOwnSubscription() {
		AppUser user = personal();
		String id = checkout(user, "personal_plus");
		Instant end = inDays(30);
		RAZORPAY.subscription(id, "active", end);
		Map<String, Object> forged = new HashMap<>(checkoutResult(id));
		forged.put("razorpaySignature", "0".repeat(64));
		problem(post(VERIFY, user, forged), 400, "invalid-payment-signature");
		problem(post(VERIFY, personal(), checkoutResult(id)), 404, "no-subscription");
		assertThat(planOf(user)).isEqualTo(FREE);

		post(VERIFY, user, checkoutResult(id)).expectStatus().isOk()
			.expectBody().jsonPath("$.status").isEqualTo("ACTIVE").jsonPath("$.planCode").isEqualTo("personal_plus")
			.jsonPath("$.source").isEqualTo("RAZORPAY").jsonPath("$.currentPeriodEnd").isEqualTo(end.toString());
		assertThat(planOf(user)).isEqualTo("personal_plus");
	}

	@Test
	void verifyAndTheWebhookActOnceInEitherOrder() {
		for (boolean verifyFirst : new boolean[] { true, false }) {
			AppUser user = personal();
			String id = checkout(user, "personal_pro");
			Instant end = inDays(30);
			RAZORPAY.subscription(id, "active", end);
			Runnable verify = () -> post(VERIFY, user, checkoutResult(id)).expectStatus().isOk();
			Runnable webhook = () -> event("subscription.activated", id, until(end));
			(verifyFirst ? verify : webhook).run();
			(verifyFirst ? webhook : verify).run();
			assertThat(planOf(user)).isEqualTo("personal_pro");
			assertThat(subscription(id).currentPeriodEnd()).isEqualTo(end);
			settle();
			emailed(user.email(), "plan-activated", 1);
		}
	}

	@Test
	void cancelKeepsThePlanUntilThePeriodEnds() {
		AppUser user = personal();
		problem(cancel(user), 404, "no-subscription");
		String id = subscribed(user, "personal_plus");
		cancel(user).expectStatus().isOk().expectBody().jsonPath("$.cancelAtPeriodEnd").isEqualTo(true);
		assertThat(RAZORPAY.requests("POST", id + "/cancel").getFirst().json().path("cancel_at_cycle_end").asInt()).isEqualTo(1);
		assertThat(planOf(user)).isEqualTo("personal_plus");
		emailed(user.email(), "subscription-cancelled", 1);
	}

	@Test
	void cancellingAHaltedSubscriptionEndsItAtOnceWithoutAnotherEmail() {
		AppUser user = personal();
		String id = subscribed(user, "personal_plus");
		event("subscription.halted", id, Map.of());
		emailed(user.email(), "back-to-free", 1);
		cancel(user).expectStatus().isNoContent();
		assertThat(RAZORPAY.requests("POST", id + "/cancel").getFirst().json().path("cancel_at_cycle_end").asInt()).isZero();
		assertThat(subscription(id).status()).isEqualTo(Status.CANCELLED);
		assertThat(subscription(id).planEndedAt()).isNotNull();
		notEmailed(user.email(), "subscription-cancelled");
		emailed(user.email(), "back-to-free", 1);
	}

	@Test
	void anUpgradeIsNowAndADowngradeAtCycleEnd() {
		AppUser user = personal();
		problem(post(CHANGE, user, plan("personal_pro", "MONTHLY")), 404, "no-subscription");
		String id = subscribed(user, "personal_plus");
		post(CHANGE, user, plan("business_pro", "MONTHLY")).expectStatus().isBadRequest();

		change(user, id, "personal_pro", "MONTHLY", "now");
		assertThat(planOf(user)).isEqualTo("personal_plus");
		updated(id, "personal_pro", BillingPeriod.MONTHLY);
		assertThat(planOf(user)).isEqualTo("personal_pro");
		emailed(user.email(), "plan-changed", 1);

		change(user, id, "personal_plus", "MONTHLY", "cycle_end");
		assertThat(planOf(user)).isEqualTo("personal_pro");
		updated(id, "personal_plus", BillingPeriod.MONTHLY);
		assertThat(planOf(user)).isEqualTo("personal_plus");

		change(user, id, "personal_plus", "YEARLY", "now");
		updated(id, "personal_plus", BillingPeriod.YEARLY);
		assertThat(subscription(id).period()).isEqualTo(BillingPeriod.YEARLY);
		change(user, id, "personal_plus", "MONTHLY", "cycle_end");
	}

	void change(AppUser user, String id, String planCode, String period, String when) {
		RAZORPAY.reset();
		post(CHANGE, user, plan(planCode, period)).expectStatus().isOk();
		JsonNode sent = RAZORPAY.requests("PATCH", id).getFirst().json();
		assertThat(sent.path("plan_id").asString()).isEqualTo(priceId(planCode, "IN", BillingPeriod.valueOf(period)));
		assertThat(sent.path("schedule_change_at").asString()).isEqualTo(when);
	}

	void updated(String id, String planCode, BillingPeriod period) {
		event("subscription.updated", id, Map.of("plan_id", priceId(planCode, "IN", period), "quantity", 1, "current_end",
				inDays(30).getEpochSecond()));
	}

	@Test
	void theEleventhCheckoutInAnHourIsRateLimited() {
		AppUser user = personal();
		for (int i = 0; i < 10; i++) {
			checkout(user, "personal_plus");
		}
		problem(post(CHECKOUT, user, plan("personal_plus", "MONTHLY")), 429, "rate-limited");
	}

	@Test
	void anActiveStoreSubscriptionRefusesAWebCheckout() {
		AppUser user = personal();
		this.mongo.insert(Subscription.builder()
			.id(Ids.newId())
			.ownerType(Subscription.OwnerType.USER)
			.ownerId(user.userId())
			.source(Subscription.Source.REVENUECAT)
			.externalId("revenuecat:" + user.userId())
			.planCode("personal_plus")
			.seats(1)
			.status(Status.ACTIVE)
			.currentPeriodEnd(inDays(30))
			.build()).block();
		problem(post(CHECKOUT, user, plan("personal_pro", "MONTHLY")), 409, "store-subscription-active");
		assertThat(RAZORPAY.requests()).isEmpty();
	}

	@Test
	void verifyingAnOldPaymentAgainDoesNotBringAnEndedPlanBack() {
		AppUser user = personal();
		String id = checkout(user, "personal_plus");
		RAZORPAY.subscription(id, "active", inDays(30));
		Map<String, Object> result = checkoutResult(id);
		post(VERIFY, user, result).expectStatus().isOk();
		Instant ended = inDays(-1);
		periodEnd(this.mongo, id, ended);
		event("subscription.cancelled", id, until(ended));
		assertThat(planOf(user)).isEqualTo(FREE);

		RAZORPAY.subscription(id, "cancelled", ended);
		Subscription before = subscription(id);
		problem(post(VERIFY, user, result), 409, "subscription-not-active");
		assertThat(subscription(id)).isEqualTo(before);
		assertThat(planOf(user)).isEqualTo(FREE);

		AppUser other = personal();
		String halted = subscribed(other, "personal_plus");
		event("subscription.halted", halted, Map.of());
		problem(post(VERIFY, other, checkoutResult(halted)), 409, "subscription-not-active");
		assertThat(subscription(halted).status()).isEqualTo(Status.HALTED);
		assertThat(planOf(other)).isEqualTo(FREE);
	}

}
