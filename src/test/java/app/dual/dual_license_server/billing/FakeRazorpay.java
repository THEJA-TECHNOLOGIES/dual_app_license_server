package app.dual.dual_license_server.billing;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import tools.jackson.databind.JsonNode;

import app.dual.dual_license_server.common.Ids;

/** Razorpay's Plans and Subscriptions API, as far as {@link RazorpayClient} uses it. */
public final class FakeRazorpay extends FakeHttpServer {

	private final Map<String, Map<String, Object>> plans = new ConcurrentHashMap<>();

	private final Map<String, Map<String, Object>> subscriptions = new ConcurrentHashMap<>();

	private final Map<String, Map<String, Object>> payments = new ConcurrentHashMap<>();

	/** A plan made in the Razorpay dashboard. */
	public String addPlan(String period, long amount, String currency) {
		String id = newId("plan");
		this.plans.put(id, Map.of("id", id, "period", period, "interval", 1, "item",
				Map.of("name", "Dashboard plan", "amount", amount, "currency", currency)));
		return id;
	}

	/** What fetching the subscription answers from now on. */
	public void subscription(String id, String status, Instant currentEnd) {
		this.subscriptions.put(id, Map.of("id", id, "status", status, "current_end", (currentEnd == null) ? 0 : currentEnd.getEpochSecond(),
				"payment_method", "card"));
	}

	/** What fetching the payment answers, and an invoice of its subscription. */
	public void payment(Map<String, Object> payment) {
		this.payments.put((String) payment.get("id"), payment);
	}

	@Override
	Reply answer(Request request) {
		String[] path = request.path().substring(1).split("/");
		if (path[1].equals("plans")) {
			if (request.method().equals("POST")) {
				JsonNode body = request.json();
				String id = addPlan(body.path("period").asString(), body.path("item").path("amount").asLong(),
						body.path("item").path("currency").asString());
				return new Reply(200, this.plans.get(id));
			}
			return (path.length == 2) ? new Reply(200, Map.of("items", List.copyOf(this.plans.values()))) : found(this.plans.get(path[2]));
		}
		if (path[1].equals("invoices")) {
			if (path.length == 2) {
				return new Reply(200, Map.of("items", this.payments.values().stream()
					.filter(payment -> request.query().equals("subscription_id=" + payment.get("subscription_id")))
					.map(payment -> Map.of("id", payment.get("invoice_id"), "payment_id", payment.get("id")))
					.toList()));
			}
			return new Reply(200, Map.of("id", path[2], "short_url", "https://rzp.test/i/" + path[2]));
		}
		if (path[1].equals("payments") && request.method().equals("GET")) {
			return found(this.payments.get(path[2]));
		}
		if (path[1].equals("payments")) {
			return new Reply(200, Map.of("id", newId("rfnd"), "payment_id", path[2], "amount", request.json().path("amount").asLong(),
					"status", "processed"));
		}
		if (path.length == 2) {
			String id = newId("sub");
			subscription(id, "created", null);
			return new Reply(200, Map.of("id", id, "status", "created", "short_url", "https://rzp.test/s/" + id));
		}
		if (path.length == 4 && path[3].equals("cancel") && request.json().path("cancel_at_cycle_end").asInt() == 0) {
			subscription(path[2], "cancelled", null);
		}
		return found(this.subscriptions.getOrDefault(path[2], Map.of("id", path[2], "status", "active", "payment_method", "card")));
	}

	private static Reply found(Object body) {
		return (body != null) ? new Reply(200, body)
				: new Reply(400, Map.of("error", Map.of("description", "The id provided does not exist")));
	}

	private static String newId(String prefix) {
		return prefix + "_" + Ids.newId().replace("-", "");
	}

}
