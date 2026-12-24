package app.dual.dual_license_server.admin;

import static app.dual.dual_license_server.auth.AuthTestSupport.randomEmail;
import static app.dual.dual_license_server.billing.BillingTestSupport.RAZORPAY;
import static app.dual.dual_license_server.billing.BillingTestSupport.eventually;
import static app.dual.dual_license_server.billing.BillingTestSupport.settle;
import static app.dual.dual_license_server.billing.BillingTestSupport.until;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

import app.dual.dual_license_server.billing.BillingEvent;
import app.dual.dual_license_server.billing.BillingTestSupport;
import app.dual.dual_license_server.billing.Subscription;
import app.dual.dual_license_server.billing.SubscriptionService;
import app.dual.dual_license_server.user.User;

/** {@link AdminTestBase} with both payment providers faked, prices stored, and Personal checkout helpers. */
abstract class BillingTestBase extends AdminTestBase {

	/** The free plan of users in tests: the old codes are seeded too and {@code free} sorts first. */
	static final String FREE = "free";

	static final String CHECKOUT = "/v1/billing/razorpay/subscriptions";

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

	/** Whole seconds, as Razorpay sends them. */
	static Instant inDays(long days) {
		return Instant.ofEpochSecond(CLOCK.instant().plus(Duration.ofDays(days)).getEpochSecond());
	}

	AppUser personal() {
		return appUser(randomEmail());
	}

	WebTestClient.ResponseSpec post(String uri, AppUser user, Object body) {
		return this.client.post().uri(uri).headers(h -> h.setBearerAuth(user.access())).bodyValue(body).exchange();
	}

	WebTestClient.ResponseSpec get(String uri, AppUser user) {
		return this.client.get().uri(uri).headers(h -> h.setBearerAuth(user.access())).exchange();
	}

	static Map<String, Object> plan(String planCode, String period) {
		return Map.of("planCode", planCode, "period", period, "region", "IN");
	}

	static String body(WebTestClient.ResponseSpec response) {
		return response.expectStatus().is2xxSuccessful().expectBody(String.class).returnResult().getResponseBody();
	}

	static void problem(WebTestClient.ResponseSpec response, int status, String type) {
		response.expectStatus().isEqualTo(status).expectBody().jsonPath("$.type").isEqualTo("/problems/" + type);
	}

	/** Starts a monthly checkout and returns the Razorpay subscription id. */
	String checkout(AppUser user, String planCode) {
		return JsonPath.read(body(post(CHECKOUT, user, plan(planCode, "MONTHLY"))), "$.subscriptionId");
	}

	/** A paid monthly subscription (checkout, then {@code subscription.activated}), its email sent. */
	String subscribed(AppUser user, String planCode) {
		String id = checkout(user, planCode);
		event("subscription.activated", id, until(inDays(30)));
		assertThat(planOf(user)).isEqualTo(planCode);
		emailed(user.email(), "plan-activated", 1);
		RAZORPAY.reset();
		return id;
	}

	String event(String type, String subscriptionId, Map<String, Object> fields) {
		return BillingTestSupport.razorpay(this.client, type, subscriptionId, fields, null);
	}

	BillingEvent stored(String eventId) {
		return this.mongo.findById(eventId, BillingEvent.class).block();
	}

	Subscription subscription(String externalId) {
		return BillingTestSupport.byExternalId(this.mongo, externalId);
	}

	User user(AppUser user) {
		return this.mongo.findById(user.userId(), User.class).block();
	}

	String planOf(AppUser user) {
		return user(user).planCode();
	}

	long emails(String email, String template) {
		return sender().billingEmails().stream().filter((email + " " + template)::equals).count();
	}

	/** Waits for the emails, then checks no extra one follows. */
	void emailed(String email, String template, long times) {
		eventually(() -> emails(email, template) >= times);
		assertThat(emails(email, template)).isEqualTo(times);
	}

	void notEmailed(String email, String template) {
		settle();
		assertThat(emails(email, template)).isZero();
	}

	/** Deletes the user's own account with an emailed code. */
	WebTestClient.ResponseSpec deleteAccount(AppUser user) {
		post("/v1/me/deletion/start", user, Map.of()).expectStatus().isAccepted();
		return post("/v1/me/deletion/confirm", user, Map.of("code", sender().lastCode(user.email())));
	}

}
