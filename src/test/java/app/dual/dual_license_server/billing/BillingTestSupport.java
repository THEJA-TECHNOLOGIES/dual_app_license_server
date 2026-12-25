package app.dual.dual_license_server.billing;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.web.reactive.server.WebTestClient;

import app.dual.dual_license_server.common.Ids;

/** The two fake providers with dummy keys, signed webhooks and prices, for every billing test. */
public final class BillingTestSupport {

	public static final FakeRazorpay RAZORPAY = new FakeRazorpay();

	public static final FakeRevenueCat REVENUECAT = new FakeRevenueCat();

	public static final String KEY_ID = "rzp_test_dummy";

	static final String KEY_SECRET = "dummy-key-secret";

	static final String WEBHOOK_SECRET = "dummy-webhook-secret";

	public static final String REVENUECAT_AUTH = "dummy-revenuecat-auth";

	private BillingTestSupport() {
	}

	/** For a {@code @DynamicPropertySource}: base URLs of the fakes, dummy keys and secrets. */
	public static void register(DynamicPropertyRegistry registry) {
		registry.add("app.razorpay.base-url", RAZORPAY::baseUrl);
		registry.add("app.razorpay.key-id", () -> KEY_ID);
		registry.add("app.razorpay.key-secret", () -> KEY_SECRET);
		registry.add("app.razorpay.webhook-secret", () -> WEBHOOK_SECRET);
		registry.add("app.revenuecat.base-url", REVENUECAT::baseUrl);
		registry.add("app.revenuecat.secret-key", () -> "dummy-revenuecat-key");
		registry.add("app.revenuecat.project-id", () -> "proj_dummy");
		registry.add("app.revenuecat.webhook-auth", () -> REVENUECAT_AUTH);
	}

	/** Resets the fakes and makes sure every paid plan has IN and US prices, monthly and yearly. */
	public static void prepare(ReactiveMongoTemplate mongo) {
		RAZORPAY.reset();
		REVENUECAT.reset();
		Map<String, Long> monthly = Map.of("personal_plus", 5000L, "personal_pro", 14900L, "business_plus", 19900L, "business_pro", 39900L);
		monthly.forEach((plan, amount) -> List.of("IN", "US").forEach(region -> {
			for (BillingPeriod period : BillingPeriod.values()) {
				String id = priceId(plan, region, period);
				long price = (period == BillingPeriod.YEARLY) ? amount * 10 : amount;
				mongo.save(new PlanPrice(id, plan, region, period, "INR", price, id, true, Instant.EPOCH, "test")).block();
			}
		}));
	}

	/** The Razorpay plan id of a price {@link #prepare} stored. */
	public static String priceId(String planCode, String region, BillingPeriod period) {
		return "plan_" + planCode + "_" + region + "_" + period;
	}

	static String hmac(String secret, String data) {
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
			return HexFormat.of().formatHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException(ex);
		}
	}

	/** What Razorpay Checkout hands back after the first payment. */
	public static Map<String, Object> checkoutResult(String subscriptionId) {
		String paymentId = "pay_" + Ids.newId();
		return Map.of("razorpayPaymentId", paymentId, "razorpaySubscriptionId", subscriptionId, "razorpaySignature",
				hmac(KEY_SECRET, paymentId + "|" + subscriptionId));
	}

	/** A webhook body; {@code fields} are added to the subscription entity, {@code payment} may be null. */
	public static String razorpayEvent(String type, String subscriptionId, Map<String, Object> fields, Map<String, Object> payment) {
		Map<String, Object> entity = new HashMap<>(fields);
		entity.put("id", subscriptionId);
		Map<String, Object> payload = new HashMap<>();
		payload.put("subscription", Map.of("entity", entity));
		if (payment != null) {
			payload.put("payment", Map.of("entity", payment));
		}
		return FakeHttpServer.JSON.writeValueAsString(Map.of("event", type, "payload", payload));
	}

	public static Map<String, Object> payment(String id, String subscriptionId, String status, long amount) {
		return Map.of("id", id, "subscription_id", subscriptionId, "invoice_id", "inv_" + id, "amount", amount, "currency", "INR", "status",
				status, "created_at", Instant.now().getEpochSecond(), "method", "upi");
	}

	/** A {@code refund.processed} or {@code refund.failed} body. */
	public static String refundEvent(String type, String refundId, String paymentId, long amount) {
		return FakeHttpServer.JSON.writeValueAsString(Map.of("event", type, "payload", Map.of("refund", Map.of("entity",
				Map.of("id", refundId, "payment_id", paymentId, "amount", amount, "currency", "INR")))));
	}

	/** Posts a Razorpay webhook; a null signature signs the body with the webhook secret. */
	public static WebTestClient.ResponseSpec razorpay(WebTestClient client, String eventId, String body, String signature) {
		return client.post().uri("/v1/webhooks/razorpay").header("X-Razorpay-Event-Id", eventId)
			.header("X-Razorpay-Signature", (signature != null) ? signature : hmac(WEBHOOK_SECRET, body)).bodyValue(body).exchange();
	}

	/** Posts a correctly signed event with a new id, expects 200 and returns the event id. */
	public static String razorpay(WebTestClient client, String type, String subscriptionId, Map<String, Object> fields,
			Map<String, Object> payment) {
		String eventId = "evt_" + Ids.newId();
		razorpay(client, eventId, razorpayEvent(type, subscriptionId, fields, payment), null).expectStatus().isOk();
		return eventId;
	}

	/** {@code current_end} for a webhook. */
	public static Map<String, Object> until(Instant periodEnd) {
		return Map.of("current_end", periodEnd.getEpochSecond());
	}

	public static Subscription byExternalId(ReactiveMongoTemplate mongo, String externalId) {
		return mongo.findOne(Query.query(Criteria.where("externalId").is(externalId)), Subscription.class).block();
	}

	/** Moves the end of the paid period, as time passing would. */
	public static void periodEnd(ReactiveMongoTemplate mongo, String externalId, Instant end) {
		mongo.updateFirst(Query.query(Criteria.where("externalId").is(externalId)), new Update().set("currentPeriodEnd", end),
				Subscription.class).block();
	}

	/** Emails are sent after the request, so poll (test code only). */
	public static void eventually(BooleanSupplier condition) {
		long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
		while (!condition.getAsBoolean()) {
			assertThat(System.nanoTime()).as("condition not met within 5s").isLessThan(deadline);
			pause(25);
		}
	}

	/** Gives an email that must not be sent time to show up. */
	public static void settle() {
		pause(300);
	}

	private static void pause(long millis) {
		try {
			Thread.sleep(millis);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(ex);
		}
	}

}
