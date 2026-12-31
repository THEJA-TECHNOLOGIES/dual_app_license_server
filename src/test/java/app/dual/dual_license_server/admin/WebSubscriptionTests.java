package app.dual.dual_license_server.admin;

import static app.dual.dual_license_server.auth.AuthTestSupport.device;
import static app.dual.dual_license_server.auth.AuthTestSupport.randomEmail;
import static app.dual.dual_license_server.auth.AuthTestSupport.randomIp;
import static app.dual.dual_license_server.billing.BillingTestSupport.payment;
import static app.dual.dual_license_server.billing.BillingTestSupport.until;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.test.web.reactive.server.WebTestClient;

import app.dual.dual_license_server.billing.BillingTestSupport;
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
		view(session(user)).expectStatus().isOk().expectBody().jsonPath("$.source").isEqualTo("REVENUECAT")
			.jsonPath("$.store").isEqualTo("APP_STORE").jsonPath("$.managementUrl").isNotEmpty()
			.jsonPath("$.monthlyAmount").isEmpty();
	}

}
