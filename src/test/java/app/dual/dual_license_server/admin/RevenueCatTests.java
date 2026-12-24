package app.dual.dual_license_server.admin;

import static app.dual.dual_license_server.billing.BillingTestSupport.REVENUECAT;
import static app.dual.dual_license_server.billing.BillingTestSupport.REVENUECAT_AUTH;
import static app.dual.dual_license_server.billing.BillingTestSupport.periodEnd;
import static app.dual.dual_license_server.billing.BillingTestSupport.until;
import static app.dual.dual_license_server.billing.FakeRevenueCat.active;
import static app.dual.dual_license_server.billing.FakeRevenueCat.expired;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.json.JsonMapper;

import app.dual.dual_license_server.billing.FakeHttpServer.Request;
import app.dual.dual_license_server.billing.FakeRevenueCat;
import app.dual.dual_license_server.billing.RevenueCatProperties;
import app.dual.dual_license_server.billing.RevenueCatWebhookService;
import app.dual.dual_license_server.billing.Subscription;
import app.dual.dual_license_server.billing.Subscription.Status;
import app.dual.dual_license_server.common.Ids;

/** Store purchases through RevenueCat: webhook, refresh, sync, one paid source, hourly job and deletion. */
class RevenueCatTests extends BillingTestBase {

	static final String SYNC = "/v1/billing/revenuecat/sync";

	@Autowired
	RevenueCatWebhookService webhooks;

	@Autowired
	RevenueCatProperties properties;

	@Autowired
	JsonMapper json;

	String payload(String id, String type, String userId, Map<String, Object> extra) {
		Map<String, Object> event = new HashMap<>(Map.of("id", id, "type", type, "app_user_id", userId, "environment", "PRODUCTION"));
		event.putAll(extra);
		return this.json.writeValueAsString(Map.of("event", event));
	}

	WebTestClient.ResponseSpec send(String authorization, String payload) {
		return this.client.post().uri("/v1/webhooks/revenuecat").headers(h -> {
			if (authorization != null) {
				h.set(HttpHeaders.AUTHORIZATION, authorization);
			}
		}).bodyValue(payload).exchange();
	}

	/** An accepted event with a new id; returns the id. */
	String storeEvent(String type, String userId, Map<String, Object> extra) {
		String id = "rc_" + Ids.newId();
		send(REVENUECAT_AUTH, payload(id, type, userId, extra)).expectStatus().isOk();
		return id;
	}

	String storeEvent(String type, AppUser user) {
		return storeEvent(type, user.userId(), Map.of());
	}

	Subscription storeSubscription(AppUser user) {
		return subscription("revenuecat:" + user.userId());
	}

	/** A user who bought {@code entitlement} in the store, activation email sent. */
	AppUser buyer(String entitlement) {
		AppUser user = personal();
		REVENUECAT.customer(user.userId(), active(entitlement, inDays(30)));
		storeEvent("INITIAL_PURCHASE", user);
		emailed(user.email(), "plan-activated", 1);
		return user;
	}

	@Test
	void aWrongOrMissingAuthorizationStoresNothing() {
		AppUser user = personal();
		String id = "rc_" + Ids.newId();
		String payload = payload(id, "INITIAL_PURCHASE", user.userId(), Map.of());
		send("wrong", payload).expectStatus().isUnauthorized();
		send(null, payload).expectStatus().isUnauthorized();
		assertThat(stored(id)).isNull();
		assertThat(REVENUECAT.requests()).isEmpty();
	}

	@Test
	void aRepeatedEventRefreshesAndEmailsOnce() {
		AppUser user = personal();
		REVENUECAT.customer(user.userId(), active("Plus", inDays(30)));
		String payload = payload("rc_" + Ids.newId(), "INITIAL_PURCHASE", user.userId(), Map.of());
		send(REVENUECAT_AUTH, payload).expectStatus().isOk();
		send(REVENUECAT_AUTH, payload).expectStatus().isOk();
		assertThat(REVENUECAT.requests("GET", user.userId())).hasSize(1);
		notEmailed(user.email(), "plan-changed");
		emailed(user.email(), "plan-activated", 1);
	}

	@Test
	void testSandboxAndAnonymousEventsAreStoredOnly() {
		AppUser user = personal();
		REVENUECAT.customer(user.userId(), active("Plus", inDays(30)));
		List<String> ids = List.of(storeEvent("TEST", user),
				storeEvent("INITIAL_PURCHASE", user.userId(), Map.of("environment", "SANDBOX")),
				storeEvent("INITIAL_PURCHASE", "$RCAnonymousID:abc", Map.of()));
		assertThat(ids).allSatisfy(id -> assertThat(stored(id).processedAt()).isNotNull());
		assertThat(REVENUECAT.requests()).isEmpty();
		assertThat(planOf(user)).isEqualTo(FREE);
	}

	@Test
	void sandboxEventsCountWhenAllowed() {
		AppUser user = personal();
		REVENUECAT.customer(user.userId(), active("Plus", inDays(30)));
		RevenueCatProperties sandbox = new RevenueCatProperties(this.properties.secretKey(), this.properties.projectId(),
				this.properties.webhookAuth(), true, this.properties.baseUrl(), this.properties.responseTimeout(),
				this.properties.entitlements());
		new RevenueCatWebhookService(sandbox, this.mongo, this.subscriptions, this.json, (Clock) CLOCK)
			.receive(REVENUECAT_AUTH, payload("rc_" + Ids.newId(), "INITIAL_PURCHASE", user.userId(), Map.of("environment", "SANDBOX"))
				.getBytes())
			.block();
		assertThat(planOf(user)).isEqualTo("personal_plus");
	}

	@Test
	void aTransferRefreshesBothUsers() {
		AppUser from = buyer("Pro");
		AppUser to = personal();
		REVENUECAT.customer(from.userId());
		REVENUECAT.customer(to.userId(), active("Pro", inDays(30)));
		storeEvent("TRANSFER", "", Map.of("transferred_from", List.of(from.userId()), "transferred_to", List.of(to.userId())));
		assertThat(planOf(from)).isEqualTo(FREE);
		assertThat(planOf(to)).isEqualTo("personal_pro");
	}

	@Test
	void entitlementsMapToPlansAndTheHigherOneWins() {
		assertThat(planOf(buyer("Plus"))).isEqualTo("personal_plus");
		assertThat(planOf(buyer("Pro"))).isEqualTo("personal_pro");
		AppUser both = personal();
		Instant end = inDays(300);
		REVENUECAT.customer(both.userId(), active("Plus", inDays(30)), active("Pro", end), active("Other", inDays(30)));
		storeEvent("INITIAL_PURCHASE", both);
		assertThat(planOf(both)).isEqualTo("personal_pro");
		assertThat(storeSubscription(both)).satisfies(sub -> {
			assertThat(sub.status()).isEqualTo(Status.ACTIVE);
			assertThat(sub.currentPeriodEnd()).isEqualTo(end);
			assertThat(sub.store()).isEqualTo("APP_STORE");
			assertThat(sub.cancelAtPeriodEnd()).isFalse();
		});
	}

	@Test
	void noAccessOrAnUnknownCustomerIsFree() {
		AppUser user = buyer("Plus");
		REVENUECAT.customer(user.userId(), expired("Plus", inDays(-1)));
		storeEvent("EXPIRATION", user);
		assertThat(planOf(user)).isEqualTo(FREE);
		assertThat(storeSubscription(user).status()).isEqualTo(Status.EXPIRED);

		AppUser unknown = personal(); // RevenueCat answers 404
		String id = storeEvent("INITIAL_PURCHASE", unknown);
		assertThat(stored(id).error()).isNull();
		assertThat(planOf(unknown)).isEqualTo(FREE);
		assertThat(storeSubscription(unknown)).isNull();
	}

	@Test
	void anOutageKeepsThePlanAndTheEventIsRetriedHourly() {
		AppUser user = buyer("Plus");
		REVENUECAT.customer(user.userId(), expired("Plus", inDays(-1)));
		REVENUECAT.fail("GET", user.userId(), 503, "Unavailable");
		String id = storeEvent("EXPIRATION", user);
		assertThat(stored(id).error()).isNotNull();
		assertThat(stored(id).processedAt()).isNull();
		this.webhooks.retryFailed().block();
		problem(post(SYNC, user, Map.of()), 502, "payment-provider-error");
		assertThat(planOf(user)).isEqualTo("personal_plus");
		assertThat(storeSubscription(user).status()).isEqualTo(Status.ACTIVE);
		notEmailed(user.email(), "back-to-free");

		REVENUECAT.recover();
		this.webhooks.retryFailed().block();
		assertThat(stored(id).error()).isNull();
		assertThat(stored(id).processedAt()).isNotNull();
		assertThat(planOf(user)).isEqualTo(FREE);
		emailed(user.email(), "back-to-free", 1);
	}

	@Test
	void theHigherPaidSourceWinsAndLosingOneKeepsTheOther() {
		AppUser user = personal();
		String razorpay = subscribed(user, "personal_plus");
		REVENUECAT.customer(user.userId(), active("Pro", inDays(30)));
		storeEvent("INITIAL_PURCHASE", user);
		assertThat(planOf(user)).isEqualTo("personal_pro");
		REVENUECAT.customer(user.userId(), expired("Pro", inDays(-1)));
		storeEvent("EXPIRATION", user);
		assertThat(planOf(user)).isEqualTo("personal_plus");
		notEmailed(user.email(), "back-to-free");

		REVENUECAT.customer(user.userId(), active("Plus", inDays(30)));
		storeEvent("INITIAL_PURCHASE", user);
		event("subscription.cancelled", razorpay, until(inDays(-1)));
		assertThat(planOf(user)).isEqualTo("personal_plus");
		notEmailed(user.email(), "back-to-free");
	}

	@Test
	void businessUsersAreSkipped() {
		AppUser owner = businessOwner();
		REVENUECAT.customer(owner.userId(), active("Plus", inDays(30)));
		storeEvent("INITIAL_PURCHASE", owner);
		problem(post(SYNC, owner, Map.of()), 403, "personal-only");
		assertThat(REVENUECAT.requests()).isEmpty();
		assertThat(planOf(owner)).isEqualTo("business-pro");
	}

	@Test
	void syncReadsRevenueCatAndAnswersWithTheSubscription() {
		AppUser user = personal();
		post(SYNC, user, Map.of()).expectStatus().isNoContent();
		REVENUECAT.customer(user.userId(), active("Pro", inDays(30)));
		post(SYNC, user, Map.of()).expectStatus().isOk()
			.expectBody().jsonPath("$.source").isEqualTo("REVENUECAT").jsonPath("$.planCode").isEqualTo("personal_pro")
			.jsonPath("$.status").isEqualTo("ACTIVE").jsonPath("$.managementUrl").isEqualTo("https://apps.apple.com/manage");
		Request sent = REVENUECAT.requests().getLast();
		assertThat(sent.path()).isEqualTo("/v2/projects/proj_dummy/customers/" + user.userId() + "/subscriptions");
		assertThat(sent.query()).contains("environment=production");
		assertThat(sent.authorization()).isEqualTo("Bearer dummy-revenuecat-key");
		notEmailed(user.email(), "plan-activated");
	}

	@Test
	void syncIsLimitedToTwentyAnHour() {
		AppUser user = personal();
		for (int i = 0; i < 20; i++) {
			post(SYNC, user, Map.of()).expectStatus().isNoContent();
		}
		problem(post(SYNC, user, Map.of()), 429, "rate-limited");
	}

	@Test
	void theHourlyJobRefreshesSubscriptionsPastTheirPeriodEnd() {
		AppUser renewed = buyer("Plus");
		AppUser lapsed = buyer("Plus");
		Instant end = inDays(60);
		REVENUECAT.customer(renewed.userId(), active("Plus", end));
		REVENUECAT.customer(lapsed.userId(), expired("Plus", inDays(-1)));
		for (AppUser user : List.of(renewed, lapsed)) {
			periodEnd(this.mongo, "revenuecat:" + user.userId(), inDays(-1));
		}
		this.subscriptions.refreshExpiredStoreSubscriptions().block();
		assertThat(planOf(renewed)).isEqualTo("personal_plus");
		assertThat(storeSubscription(renewed).currentPeriodEnd()).isEqualTo(end);
		assertThat(planOf(lapsed)).isEqualTo(FREE);
	}

	@Test
	void deletingAnAccountSaysWhenAStoreSubscriptionStillRenews() {
		deleteAccount(buyer("Plus")).expectStatus().isOk().expectBody().jsonPath("$.storeSubscriptionActive").isEqualTo(true);

		AppUser cancelled = buyer("Plus");
		REVENUECAT.customer(cancelled.userId(), FakeRevenueCat.subscription("Plus", true, "active", "will_not_renew", inDays(30)));
		storeEvent("CANCELLATION", cancelled.userId(), Map.of("cancel_reason", "UNSUBSCRIBE"));
		deleteAccount(cancelled).expectStatus().isNoContent();
		deleteAccount(personal()).expectStatus().isNoContent();
	}

	@Test
	void eachStoreEventSendsItsEmailOnce() {
		AppUser user = buyer("Plus");
		REVENUECAT.customer(user.userId(), active("Pro", inDays(30)));
		storeEvent("PRODUCT_CHANGE", user);
		emailed(user.email(), "plan-changed", 1);

		REVENUECAT.customer(user.userId(), FakeRevenueCat.subscription("Pro", true, "in_grace_period", "will_renew", inDays(3)));
		storeEvent("BILLING_ISSUE", user.userId(), Map.of("grace_period_expiration_at_ms", inDays(3).toEpochMilli()));
		assertThat(storeSubscription(user).status()).isEqualTo(Status.BILLING_ISSUE);
		assertThat(planOf(user)).isEqualTo("personal_pro");
		emailed(user.email(), "store-billing-issue", 1);

		REVENUECAT.customer(user.userId(), FakeRevenueCat.subscription("Pro", true, "active", "will_not_renew", inDays(3)));
		storeEvent("CANCELLATION", user.userId(), Map.of("cancel_reason", "UNSUBSCRIBE"));
		assertThat(storeSubscription(user).cancelAtPeriodEnd()).isTrue();
		emailed(user.email(), "subscription-cancelled", 1);

		REVENUECAT.customer(user.userId(), expired("Pro", inDays(-1)));
		storeEvent("EXPIRATION", user);
		emailed(user.email(), "back-to-free", 1);
		emailed(user.email(), "plan-activated", 1);
		emailed(user.email(), "plan-changed", 1);
	}

}
