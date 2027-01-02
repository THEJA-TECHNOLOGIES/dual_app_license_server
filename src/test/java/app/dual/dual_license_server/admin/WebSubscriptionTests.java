package app.dual.dual_license_server.admin;

import static app.dual.dual_license_server.auth.AuthTestSupport.device;
import static app.dual.dual_license_server.auth.AuthTestSupport.randomEmail;
import static app.dual.dual_license_server.auth.AuthTestSupport.randomIp;
import static app.dual.dual_license_server.billing.BillingTestSupport.KEY_ID;
import static app.dual.dual_license_server.billing.BillingTestSupport.RAZORPAY;
import static app.dual.dual_license_server.billing.BillingTestSupport.checkoutResult;
import static app.dual.dual_license_server.billing.BillingTestSupport.payment;
import static app.dual.dual_license_server.billing.BillingTestSupport.periodEnd;
import static app.dual.dual_license_server.billing.BillingTestSupport.priceId;
import static app.dual.dual_license_server.billing.BillingTestSupport.until;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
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

import app.dual.dual_license_server.billing.AutoRefund;
import app.dual.dual_license_server.billing.BillingPeriod;
import app.dual.dual_license_server.billing.BillingTestSupport;
import app.dual.dual_license_server.billing.Payment;
import app.dual.dual_license_server.billing.Refund;
import app.dual.dual_license_server.billing.Subscription;
import app.dual.dual_license_server.billing.WebHandoff;
import app.dual.dual_license_server.billing.WebSession;
import app.dual.dual_license_server.common.Hashes;
import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.user.User;

/** The website's Manage subscription page: sign-in by code or from the app, its 30-minute session and the plan it shows. */
class WebSubscriptionTests extends BillingTestBase {

	private static final String WEB = "/v1/web/subscription";

	WebTestClient.ResponseSpec open(String path, Map<String, Object> body) {
		return this.client.post().uri(WEB + path).header("X-Forwarded-For", randomIp()).bodyValue(body).exchange();
	}

	WebTestClient.ResponseSpec view(String token) {
		return this.client.get().uri(WEB).headers(h -> h.setBearerAuth(token)).exchange();
	}

	String handoffCode(AppUser user) {
		return JsonPath.read(body(post(WEB + "/handoff", user, Map.of())), "$.code");
	}

	/** A session from the app's link. */
	String session(AppUser user) {
		return JsonPath.read(body(open("/handoff/verify", Map.of("code", handoffCode(user)))), "$.token");
	}

	void storeSubscribed(AppUser user) {
		this.mongo.insert(Subscription.builder()
			.id(Ids.newId())
			.ownerType(Subscription.OwnerType.USER)
			.ownerId(user.userId())
			.source(Subscription.Source.REVENUECAT)
			.externalId("revenuecat:" + user.userId())
			.planCode("personal_plus")
			.seats(1)
			.status(Subscription.Status.ACTIVE)
			.currentPeriodEnd(inDays(30))
			.store("APP_STORE")
			.managementUrl("https://apps.apple.com/account/subscriptions")
			.build()).block();
		this.mongo.updateFirst(Query.query(Criteria.where("_id").is(user.userId())), new Update().set("planCode", "personal_plus"),
				User.class).block();
	}

	WebTestClient.ResponseSpec quote(String token, String planCode) {
		return this.client.get().uri(WEB + "/quote?planCode=" + planCode).headers(h -> h.setBearerAuth(token)).exchange();
	}

	WebTestClient.ResponseSpec change(String token, String planCode) {
		return this.client.post().uri(WEB + "/change").headers(h -> h.setBearerAuth(token)).bodyValue(Map.of("planCode", planCode)).exchange();
	}

	WebTestClient.ResponseSpec cancel(String token, boolean refund) {
		return this.client.post().uri(WEB + "/cancel").headers(h -> h.setBearerAuth(token)).bodyValue(Map.of("refund", refund)).exchange();
	}

	/** Chooses a plan and returns the Razorpay subscription behind the page to open. */
	String openedPage(String token, String planCode) {
		String url = JsonPath.read(body(change(token, planCode)), "$.checkoutUrl");
		assertThat(url).startsWith("https://rzp.test/s/");
		return url.substring(url.lastIndexOf('/') + 1);
	}

	/** Plus, paid {@code daysAgo} days ago and renewing in 15 days; returns the Razorpay subscription id. */
	String paidPlus(AppUser user, long daysAgo) {
		String id = subscribed(user, "personal_plus");
		String paymentId = "pay_" + Ids.newId();
		BillingTestSupport.razorpay(this.client, "subscription.charged", id, until(inDays(15)), payment(paymentId, id, "captured", 5000));
		periodEnd(this.mongo, id, inDays(15));
		paidAt(paymentId, inDays(-daysAgo));
		RAZORPAY.reset();
		return id;
	}

	void paidAt(String paymentId, Instant at) {
		this.mongo.updateFirst(Query.query(Criteria.where("razorpayPaymentId").is(paymentId)), new Update().set("paidAt", at), Payment.class)
			.block();
	}

	/** Approves a replacement on Razorpay's page; {@code upfront} is what that charged, 0 for nothing. */
	void approve(String id, long upfront) {
		String paymentId = "pay_" + Ids.newId();
		Map<String, Object> charge = payment(paymentId, id, "captured", upfront);
		RAZORPAY.payment(charge);
		BillingTestSupport.razorpay(this.client, "subscription.authenticated", id, Map.of(), (upfront > 0) ? charge : null);
	}

	List<Refund> refundsOf(AppUser user) {
		List<String> payments = this.mongo.find(Query.query(Criteria.where("ownerId").is(user.userId())), Payment.class).map(Payment::id)
			.collectList().block();
		return this.mongo.find(Query.query(Criteria.where("paymentId").in(payments)), Refund.class).collectList().block();
	}

	void expire(Class<?> type, String value) {
		this.mongo.updateFirst(Query.query(Criteria.where("_id").is(Hashes.sha256(value))),
				new Update().set("expiresAt", CLOCK.instant().minusSeconds(1)), type).block();
	}

	@Test
	void signsInWithAnEmailedCodeForThirtyMinutes() {
		AppUser user = personal();
		open("/start", Map.of("email", user.email())).expectStatus().isAccepted().expectBody().isEmpty();
		String code = sender().lastCode(user.email());
		Instant before = CLOCK.instant();
		String session = body(open("/verify", Map.of("email", user.email(), "code", code)));
		assertThat(Instant.parse(JsonPath.<String>read(session, "$.expiresAt"))).isBetween(before.plus(Duration.ofMinutes(30)).minusSeconds(1),
				CLOCK.instant().plus(Duration.ofMinutes(30)));
		String token = JsonPath.read(session, "$.token");
		view(token).expectStatus().isOk().expectBody().jsonPath("$.email").isEqualTo(user.email())
			.jsonPath("$.status").isEqualTo("FREE").jsonPath("$.accountsUsed").isEqualTo(0);
		// Only the hash is stored, and the code works once.
		assertThat(this.mongo.findById(token, WebSession.class).block()).isNull();
		assertThat(this.mongo.findById(Hashes.sha256(token), WebSession.class).block()).isNotNull();
		problem(open("/verify", Map.of("email", user.email(), "code", code)), 401, "invalid-code");

		expire(WebSession.class, token);
		problem(view(token), 401, "session-expired");
	}

	@Test
	void unknownAndBusinessEmailsGetTheSameAnswerButNoCode() {
		for (String email : new String[] { randomEmail(), businessOwner().email() }) {
			int sent = sender().sentCount(email);
			open("/start", Map.of("email", email)).expectStatus().isAccepted().expectBody().isEmpty();
			assertThat(sender().sentCount(email)).isEqualTo(sent);
			problem(open("/verify", Map.of("email", email, "code", "000000x")), 401, "invalid-code");
		}
	}

	@Test
	void itsCodeSignsInNowhereElse() {
		AppUser user = personal();
		open("/start", Map.of("email", user.email())).expectStatus().isAccepted();
		String code = sender().lastCode(user.email());
		problem(this.client.post().uri("/v1/account-deletion/verify").header("X-Forwarded-For", randomIp())
			.bodyValue(Map.of("email", user.email(), "code", code)).exchange(), 401, "invalid-code");
		problem(this.client.post().uri("/v1/auth/email/verify").header("X-Forwarded-For", randomIp())
			.bodyValue(Map.of("email", user.email(), "code", code, "device", device("install-web"))).exchange(), 401, "invalid-code");
	}

	@Test
	void theAppsCodeWorksOnce() {
		AppUser user = personal();
		String code = handoffCode(user);
		assertThat(this.mongo.findById(Hashes.sha256(code), WebHandoff.class).block()).isNotNull();
		String token = JsonPath.read(body(open("/handoff/verify", Map.of("code", code))), "$.token");
		view(token).expectStatus().isOk().expectBody().jsonPath("$.email").isEqualTo(user.email());
		problem(open("/handoff/verify", Map.of("code", code)), 401, "invalid-handoff");
		problem(open("/handoff/verify", Map.of("code", "unknown")), 401, "invalid-handoff");

		String late = handoffCode(user);
		expire(WebHandoff.class, late);
		problem(open("/handoff/verify", Map.of("code", late)), 401, "invalid-handoff");
	}

	@Test
	void onlyASignedInPersonalUserGetsTheAppsCode() {
		this.client.post().uri(WEB + "/handoff").exchange().expectStatus().isUnauthorized();
		problem(post(WEB + "/handoff", businessOwner(), Map.of()), 403, "personal-only");
		AppUser user = personal();
		for (int i = 0; i < 30; i++) {
			handoffCode(user);
		}
		problem(post(WEB + "/handoff", user, Map.of()), 429, "rate-limited");
	}

	@Test
	void theSessionAndTheAccessTokenAreNotInterchangeable() {
		AppUser user = personal();
		String token = session(user);
		this.client.get().uri("/v1/me").headers(h -> h.setBearerAuth(token)).exchange().expectStatus().isUnauthorized();
		this.client.post().uri(WEB + "/handoff").headers(h -> h.setBearerAuth(token)).exchange().expectStatus().isUnauthorized();
		problem(view(user.access()), 401, "session-expired");
		problem(this.client.get().uri(WEB).exchange(), 401, "session-expired");
	}

	@Test
	void signingOutEndsTheSession() {
		String token = session(personal());
		for (int i = 0; i < 2; i++) {
			this.client.post().uri(WEB + "/logout").headers(h -> h.setBearerAuth(token)).exchange().expectStatus().isNoContent();
		}
		problem(view(token), 401, "session-expired");
	}

	@Test
	void aDeletedAccountLosesItsSession() {
		AppUser user = personal();
		String token = session(user);
		deleteAccount(user).expectStatus().isNoContent();
		problem(view(token), 401, "session-expired");
	}

	@Test
	void showsAPaidPlanAndItsCancellation() {
		AppUser user = personal();
		String id = subscribed(user, "personal_plus");
		BillingTestSupport.razorpay(this.client, "subscription.charged", id, until(inDays(30)),
				payment("pay_" + Ids.newId(), id, "captured", 5000));
		String token = session(user);
		view(token).expectStatus().isOk().expectBody().jsonPath("$.planCode").isEqualTo("personal_plus")
			.jsonPath("$.planName").isEqualTo("Personal Plus").jsonPath("$.status").isEqualTo("ACTIVE")
			.jsonPath("$.source").isEqualTo("RAZORPAY").jsonPath("$.monthlyAmount").isEqualTo(50.0)
			.jsonPath("$.renewsOn").isNotEmpty().jsonPath("$.endsOn").isEmpty()
			.jsonPath("$.firstPaidOn").isNotEmpty().jsonPath("$.paymentMethod").isEqualTo("upi");

		this.mongo.updateFirst(Query.query(Criteria.where("externalId").is(id)), new Update().set("cancelAtPeriodEnd", true),
				Subscription.class).block();
		view(token).expectStatus().isOk().expectBody().jsonPath("$.status").isEqualTo("CANCELLED")
			.jsonPath("$.renewsOn").isEmpty().jsonPath("$.endsOn").isNotEmpty();
	}

	@Test
	void showsWhereAStoreSubscriptionIsManaged() {
		AppUser user = personal();
		storeSubscribed(user);
		view(session(user)).expectStatus().isOk().expectBody().jsonPath("$.source").isEqualTo("REVENUECAT")
			.jsonPath("$.store").isEqualTo("APP_STORE").jsonPath("$.managementUrl").isNotEmpty()
			.jsonPath("$.monthlyAmount").isEmpty();
	}

	@Test
	void buyingStartsThePlanOnlyOnceRazorpayConfirms() {
		AppUser user = personal();
		String token = session(user);
		quote(token, "personal_plus").expectStatus().isOk().expectBody().jsonPath("$.dueToday").isEqualTo(50.0)
			.jsonPath("$.nextAmount").isEqualTo(50.0).jsonPath("$.nextOn").isNotEmpty();
		String id = openedPage(token, "personal_plus");
		assertThat(planOf(user)).isEqualTo(FREE);
		view(token).expectBody().jsonPath("$.status").isEqualTo("FREE").jsonPath("$.canCancelWithRefund").isEqualTo(false);
		// Going back and paying again opens the same page, never a second subscription.
		assertThat(openedPage(token, "personal_plus")).isEqualTo(id);
		assertThat(RAZORPAY.requests("POST", "/v1/subscriptions")).hasSize(1);

		event("subscription.activated", id, until(inDays(30)));
		assertThat(planOf(user)).isEqualTo("personal_plus");
		// The payment hasn't arrived yet, so nothing is promised.
		view(token).expectBody().jsonPath("$.canCancelWithRefund").isEmpty();
		BillingTestSupport.razorpay(this.client, "subscription.charged", id, until(inDays(30)), payment("pay_" + Ids.newId(), id, "captured", 5000));
		view(token).expectBody().jsonPath("$.status").isEqualTo("ACTIVE").jsonPath("$.canCancelWithRefund").isEqualTo(true)
			.jsonPath("$.refundableAmount").isEqualTo(50.0).jsonPath("$.lastPayment.planCode").isEqualTo("personal_plus")
			.jsonPath("$.lastPayment.amount").isEqualTo(50.0).jsonPath("$.lastPayment.nextAmount").isEqualTo(50.0);
		problem(change(token, "personal_plus"), 409, "already-subscribed");
	}

	WebTestClient.ResponseSpec paid(String token, Map<String, Object> result) {
		return this.client.post().uri(WEB + "/payment").headers(h -> h.setBearerAuth(token)).bodyValue(result).exchange();
	}

	@Test
	void payingInCheckoutOnTheWebsiteShowsThePaymentAtOnce() {
		AppUser user = personal();
		String token = session(user);
		String checkout = body(change(token, "personal_plus"));
		assertThat(JsonPath.<String>read(checkout, "$.checkout.keyId")).isEqualTo(KEY_ID);
		assertThat(JsonPath.<Integer>read(checkout, "$.checkout.amount")).isEqualTo(5000);
		String id = JsonPath.read(checkout, "$.checkout.subscriptionId");
		RAZORPAY.subscription(id, "active", inDays(30));
		Map<String, Object> result = checkoutResult(id);
		Map<String, Object> charge = payment((String) result.get("razorpayPaymentId"), id, "captured", 5000);
		RAZORPAY.payment(charge);

		Map<String, Object> forged = new HashMap<>(result);
		forged.put("razorpaySignature", "0".repeat(64));
		problem(paid(token, forged), 400, "invalid-payment-signature");
		problem(paid(session(personal()), result), 404, "no-subscription");
		problem(paid("unknown", result), 401, "session-expired");
		assertThat(planOf(user)).isEqualTo(FREE);

		// Repeated, and followed by the webhook, it stays one payment.
		for (int i = 0; i < 2; i++) {
			paid(token, result).expectStatus().isOk().expectBody().jsonPath("$.planCode").isEqualTo("personal_plus")
				.jsonPath("$.status").isEqualTo("ACTIVE").jsonPath("$.lastPayment.amount").isEqualTo(50.0)
				.jsonPath("$.canCancelWithRefund").isEqualTo(true);
		}
		BillingTestSupport.razorpay(this.client, "subscription.charged", id, until(inDays(30)), charge);
		assertThat(this.mongo.count(Query.query(Criteria.where("ownerId").is(user.userId())), Payment.class).block()).isEqualTo(1);
		emailed(user.email(), "plan-activated", 1);

		// An upgrade the same way.
		checkout = body(change(token, "personal_pro"));
		int due = JsonPath.read(checkout, "$.checkout.amount");
		id = JsonPath.read(checkout, "$.checkout.subscriptionId");
		result = checkoutResult(id);
		RAZORPAY.payment(payment((String) result.get("razorpayPaymentId"), id, "captured", due));
		paid(token, result).expectStatus().isOk().expectBody().jsonPath("$.planCode").isEqualTo("personal_pro")
			.jsonPath("$.lastPayment.amount").isEqualTo(due / 100.0);
	}

	@Test
	void anUpgradeChargesTheDaysLeftAndStartsOnceApproved() {
		AppUser user = personal();
		String old = paidPlus(user, 20);
		String token = session(user);
		double due = JsonPath.<Number>read(body(quote(token, "personal_pro")), "$.dueToday").doubleValue();
		// Half of a month of the 99 rupees between the plans.
		assertThat(due).isBetween(46.0, 54.0);
		assertThat(RAZORPAY.requests()).isEmpty();

		String id = openedPage(token, "personal_pro");
		JsonNode sent = RAZORPAY.requests("POST", "/v1/subscriptions").getFirst().json();
		assertThat(sent.path("plan_id").asString()).isEqualTo(priceId("personal_pro", "IN", BillingPeriod.MONTHLY));
		assertThat(sent.path("notes").path("userId").asString()).isEqualTo(user.userId());
		assertThat(sent.path("start_at").asLong()).isEqualTo(subscription(old).currentPeriodEnd().getEpochSecond());
		assertThat(sent.path("addons").path(0).path("item").path("amount").asLong()).isEqualTo(Math.round(due * 100));
		assertThat(planOf(user)).isEqualTo("personal_plus");

		approve(id, Math.round(due * 100));
		assertThat(planOf(user)).isEqualTo("personal_pro");
		assertThat(RAZORPAY.requests("POST", old + "/cancel").getFirst().json().path("cancel_at_cycle_end").asInt()).isEqualTo(1);
		emailed(user.email(), "plan-changed", 1);
		view(token).expectBody().jsonPath("$.planCode").isEqualTo("personal_pro").jsonPath("$.status").isEqualTo("ACTIVE")
			.jsonPath("$.renewsOn").isNotEmpty().jsonPath("$.scheduledPlanName").isEmpty()
			.jsonPath("$.lastPayment.planCode").isEqualTo("personal_pro").jsonPath("$.lastPayment.amount").isEqualTo(due);
		get("/v1/billing/subscription", user).expectBody().jsonPath("$.planCode").isEqualTo("personal_pro").jsonPath("$.status").isEqualTo("ACTIVE");
		problem(change(token, "personal_plus"), 409, "change-pending");

		// The renewal: the old one ends, the new one is charged.
		event("subscription.cancelled", old, until(CLOCK.instant()));
		assertThat(planOf(user)).isEqualTo("personal_pro");
		BillingTestSupport.razorpay(this.client, "subscription.charged", id, until(inDays(45)), payment("pay_" + Ids.newId(), id, "captured", 14900));
		assertThat(planOf(user)).isEqualTo("personal_pro");
		assertThat(subscription(id).status()).isEqualTo(Subscription.Status.ACTIVE);
	}

	@Test
	void anUpgradeCancelledBeforeItsRenewalKeepsThePlanPaidFor() {
		AppUser user = personal();
		String old = paidPlus(user, 20);
		String token = session(user);
		String id = openedPage(token, "personal_pro");
		approve(id, 5000);
		cancel(token, false).expectStatus().isOk().expectBody().jsonPath("$.status").isEqualTo("CANCELLED")
			.jsonPath("$.planCode").isEqualTo("personal_pro").jsonPath("$.endsOn").isNotEmpty();
		// What the app asks for at start works the plan out again.
		post("/v1/billing/revenuecat/sync", user, Map.of()).expectStatus().isOk();
		assertThat(planOf(user)).isEqualTo("personal_pro");

		periodEnd(this.mongo, id, CLOCK.instant().minusSeconds(1));
		event("subscription.cancelled", old, until(CLOCK.instant().minusSeconds(1)));
		assertThat(planOf(user)).isEqualTo(FREE);
	}

	@Test
	void aLowerPlanChargesNothingNowAndStartsAtTheRenewal() {
		AppUser user = personal();
		String old = subscribed(user, "personal_pro");
		String token = session(user);
		quote(token, "personal_plus").expectStatus().isOk().expectBody().jsonPath("$.dueToday").isEqualTo(0.0)
			.jsonPath("$.nextAmount").isEqualTo(50.0);
		String id = openedPage(token, "personal_plus");
		assertThat(RAZORPAY.requests("POST", "/v1/subscriptions").getFirst().json().has("addons")).isFalse();
		approve(id, 0);
		assertThat(planOf(user)).isEqualTo("personal_pro");
		view(token).expectBody().jsonPath("$.planCode").isEqualTo("personal_pro").jsonPath("$.status").isEqualTo("ACTIVE")
			.jsonPath("$.scheduledPlanName").isEqualTo("Personal Plus").jsonPath("$.scheduledOn").isNotEmpty();
		get("/v1/billing/subscription", user).expectBody().jsonPath("$.planCode").isEqualTo("personal_pro")
			.jsonPath("$.status").isEqualTo("ACTIVE").jsonPath("$.cancelAtPeriodEnd").isEqualTo(false);

		event("subscription.cancelled", old, until(CLOCK.instant()));
		assertThat(planOf(user)).isEqualTo("personal_plus");
		notEmailed(user.email(), "back-to-free");
	}

	@Test
	void cancellingWithinSevenDaysRefundsThePlanOnce() {
		AppUser user = personal();
		String id = paidPlus(user, 6);
		String token = session(user);
		view(token).expectBody().jsonPath("$.canCancelWithRefund").isEqualTo(true).jsonPath("$.refundableAmount").isEqualTo(50.0);
		cancel(token, true).expectStatus().isOk().expectBody().jsonPath("$.status").isEqualTo("FREE")
			.jsonPath("$.refund.status").isEqualTo("PROCESSING").jsonPath("$.refund.amount").isEqualTo(50.0)
			.jsonPath("$.refund.planName").isEqualTo("Personal Plus").jsonPath("$.refund.refundTo").isEqualTo("upi")
			.jsonPath("$.canCancelWithRefund").isEqualTo(false);
		assertThat(planOf(user)).isEqualTo(FREE);
		assertThat(RAZORPAY.requests("POST", "/refund")).hasSize(1);
		assertThat(RAZORPAY.requests("POST", id + "/cancel").getLast().json().path("cancel_at_cycle_end").asInt()).isZero();
		assertThat(subscription(id).status()).isEqualTo(Subscription.Status.CANCELLED);
		for (Refund refund : refundsOf(user)) {
			Payment of = this.mongo.findById(refund.paymentId(), Payment.class).block();
			String event = BillingTestSupport.refundEvent("refund.processed", refund.razorpayRefundId(), of.razorpayPaymentId(), refund.amount());
			BillingTestSupport.razorpay(this.client, "evt_" + Ids.newId(), event, null).expectStatus().isOk();
		}
		view(token).expectBody().jsonPath("$.refund.status").isEqualTo("REFUNDED").jsonPath("$.refund.finishedOn").isNotEmpty();

		// Buying again is fine, a second automatic refund is not; a normal cancel still is.
		RAZORPAY.reset();
		String again = openedPage(token, "personal_plus");
		event("subscription.activated", again, until(inDays(30)));
		BillingTestSupport.razorpay(this.client, "subscription.charged", again, until(inDays(30)),
				payment("pay_" + Ids.newId(), again, "captured", 5000));
		view(token).expectBody().jsonPath("$.canCancelWithRefund").isEqualTo(false).jsonPath("$.refundableAmount").isEmpty();
		problem(cancel(token, true), 409, "refund-already-used");
		assertThat(RAZORPAY.requests("POST", "/refund")).isEmpty();
		assertThat(planOf(user)).isEqualTo("personal_plus");
		cancel(token, false).expectStatus().isOk().expectBody().jsonPath("$.status").isEqualTo("CANCELLED");
	}

	@Test
	void cancellingAnUpgradeWithinSevenDaysRefundsOnlyItAndGoesBackToThePlanBefore() {
		AppUser user = personal();
		String old = paidPlus(user, 5);
		String token = session(user);
		String id = openedPage(token, "personal_pro");
		approve(id, 4900);
		view(token).expectBody().jsonPath("$.canCancelWithRefund").isEqualTo(true).jsonPath("$.refundableAmount").isEqualTo(49.0);
		cancel(token, true).expectStatus().isOk().expectBody().jsonPath("$.planCode").isEqualTo("personal_plus")
			.jsonPath("$.status").isEqualTo("CANCELLED").jsonPath("$.endsOn").isNotEmpty().jsonPath("$.renewsOn").isEmpty()
			.jsonPath("$.refund.amount").isEqualTo(49.0).jsonPath("$.refund.planName").isEqualTo("Personal Pro")
			.jsonPath("$.canCancelWithRefund").isEqualTo(false).jsonPath("$.scheduledPlanName").isEmpty();
		assertThat(RAZORPAY.requests("POST", "/refund")).hasSize(1);
		assertThat(RAZORPAY.requests("POST", id + "/cancel").getLast().json().path("cancel_at_cycle_end").asInt()).isZero();
		// Plus was told to stop at its renewal when the upgrade was approved, and stays so.
		assertThat(RAZORPAY.requests("POST", old + "/cancel")).hasSize(1).allMatch(sent -> sent.json().path("cancel_at_cycle_end").asInt() == 1);
		event("subscription.cancelled", id, Map.of());
		post("/v1/billing/revenuecat/sync", user, Map.of()).expectStatus().isOk();
		assertThat(planOf(user)).isEqualTo("personal_plus");
		problem(cancel(token, true), 409, "subscription-not-active");
		problem(change(token, "personal_pro"), 409, "subscription-not-active");

		event("subscription.cancelled", old, until(CLOCK.instant().minusSeconds(1)));
		assertThat(planOf(user)).isEqualTo(FREE);
	}

	@Test
	void cancellingAfterChoosingALowerPlanRefundsThePlanPaidForAndStopsBoth() {
		AppUser user = personal();
		String old = subscribed(user, "personal_pro");
		BillingTestSupport.razorpay(this.client, "subscription.charged", old, until(inDays(30)),
				payment("pay_" + Ids.newId(), old, "captured", 14900));
		String token = session(user);
		String id = openedPage(token, "personal_plus");
		approve(id, 0);
		problem(change(token, "personal_plus"), 409, "change-pending");
		cancel(token, true).expectStatus().isOk().expectBody().jsonPath("$.status").isEqualTo("FREE")
			.jsonPath("$.refund.amount").isEqualTo(149.0);
		assertThat(planOf(user)).isEqualTo(FREE);
		for (String subscription : List.of(old, id)) {
			assertThat(RAZORPAY.requests("POST", subscription + "/cancel").getLast().json().path("cancel_at_cycle_end").asInt()).isZero();
			assertThat(subscription(subscription).planEndedAt()).isNotNull();
		}
	}

	@Test
	void anUpgradeAfterTheSevenDaysIsNotRefunded() {
		AppUser user = personal();
		paidPlus(user, 8);
		String token = session(user);
		approve(openedPage(token, "personal_pro"), 4900);
		view(token).expectBody().jsonPath("$.canCancelWithRefund").isEqualTo(false);
		problem(cancel(token, true), 409, "refund-not-available");
		cancel(token, false).expectStatus().isOk().expectBody().jsonPath("$.planCode").isEqualTo("personal_pro");
		assertThat(RAZORPAY.requests("POST", "/refund")).isEmpty();
	}

	@Test
	void afterSevenDaysCancellingKeepsThePlanAndRefundsNothing() {
		AppUser user = personal();
		String id = paidPlus(user, 8);
		String token = session(user);
		view(token).expectBody().jsonPath("$.canCancelWithRefund").isEqualTo(false);
		problem(cancel(token, true), 409, "refund-not-available");
		cancel(token, false).expectStatus().isOk().expectBody().jsonPath("$.status").isEqualTo("CANCELLED")
			.jsonPath("$.planCode").isEqualTo("personal_plus").jsonPath("$.refund").isEmpty();
		assertThat(RAZORPAY.requests("POST", id + "/cancel").getFirst().json().path("cancel_at_cycle_end").asInt()).isEqualTo(1);
		assertThat(RAZORPAY.requests("POST", "/refund")).isEmpty();
		assertThat(planOf(user)).isEqualTo("personal_plus");
		problem(cancel(token, false), 409, "subscription-not-active");
		problem(change(token, "personal_pro"), 409, "subscription-not-active");
	}

	@Test
	void aFailedRefundChangesNothingAndCanBeTriedAgain() {
		AppUser user = personal();
		paidPlus(user, 1);
		String token = session(user);
		RAZORPAY.fail("POST", "/refund", 500, "Server error");
		problem(cancel(token, true), 502, "payment-provider-error");
		assertThat(planOf(user)).isEqualTo("personal_plus");
		assertThat(refundsOf(user)).isEmpty();

		// While one attempt runs, another is refused.
		lockedUntil(user, CLOCK.instant().plusSeconds(60));
		RAZORPAY.reset();
		problem(cancel(token, true), 409, "refund-already-used");
		assertThat(RAZORPAY.requests("POST", "/refund")).isEmpty();
		lockedUntil(user, CLOCK.instant().minusSeconds(1));
		// Past the 7 days it can be finished for a day, never months later.
		this.mongo.updateFirst(Query.query(Criteria.where("ownerId").is(user.userId())), new Update().set("paidAt", inDays(-8)), Payment.class)
			.block();
		requestedAt(user, CLOCK.instant().minus(Duration.ofHours(25)));
		problem(cancel(token, true), 409, "refund-not-available");
		assertThat(RAZORPAY.requests("POST", "/refund")).isEmpty();
		requestedAt(user, CLOCK.instant().minus(Duration.ofHours(23)));
		cancel(token, true).expectStatus().isOk().expectBody().jsonPath("$.status").isEqualTo("FREE").jsonPath("$.refund.amount").isEqualTo(50.0);
		assertThat(refundsOf(user)).hasSize(1);
	}

	void lockedUntil(AppUser user, Instant at) {
		this.mongo.updateFirst(Query.query(Criteria.where("_id").is(user.userId())), new Update().set("lockedUntil", at), AutoRefund.class).block();
	}

	void requestedAt(AppUser user, Instant at) {
		this.mongo.updateFirst(Query.query(Criteria.where("_id").is(user.userId())), new Update().set("requestedAt", at), AutoRefund.class).block();
	}

	@Test
	void storeSubscriptionsAreNeverTouched() {
		AppUser user = personal();
		storeSubscribed(user);
		String token = session(user);
		view(token).expectBody().jsonPath("$.managementUrl").isNotEmpty().jsonPath("$.canCancelWithRefund").isEmpty();
		problem(quote(token, "personal_pro"), 409, "store-subscription-active");
		problem(change(token, "personal_pro"), 409, "store-subscription-active");
		problem(cancel(token, false), 409, "store-subscription-active");
		problem(cancel(token, true), 409, "store-subscription-active");
		assertThat(RAZORPAY.requests()).isEmpty();
	}

	@Test
	void onlyPaidPersonalPlansAndOnlyALiveSession() {
		AppUser user = personal();
		String token = session(user);
		for (String code : List.of("business_plus", "personal_free", "personal_nope")) {
			quote(token, code).expectStatus().isBadRequest();
			change(token, code).expectStatus().isBadRequest();
		}
		problem(cancel(token, false), 404, "no-subscription");
		for (String wrong : List.of("unknown", user.access(), businessOwner().access())) {
			problem(quote(wrong, "personal_plus"), 401, "session-expired");
			problem(change(wrong, "personal_plus"), 401, "session-expired");
			problem(cancel(wrong, false), 401, "session-expired");
		}
		// A session of someone who joined a Business meanwhile.
		this.mongo.updateFirst(Query.query(Criteria.where("_id").is(user.userId())), new Update().set("edition", User.Edition.BUSINESS), User.class)
			.block();
		problem(change(token, "personal_plus"), 401, "session-expired");
		assertThat(RAZORPAY.requests()).isEmpty();
	}

}
