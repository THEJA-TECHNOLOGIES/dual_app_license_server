package app.dual.dual_license_server.billing;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** RevenueCat's API v2 customer subscriptions; an unknown customer is 404, as the real one. */
public final class FakeRevenueCat extends FakeHttpServer {

	private final Map<String, List<Map<String, Object>>> customers = new ConcurrentHashMap<>();

	/** What the customer has from now on (nothing: known, without subscriptions). */
	@SafeVarargs
	public final void customer(String userId, Map<String, Object>... subscriptions) {
		this.customers.put(userId, List.of(subscriptions));
	}

	/** An App Store subscription with access that renews at {@code endsAt}. */
	public static Map<String, Object> active(String entitlement, Instant endsAt) {
		return subscription(entitlement, true, "active", "will_renew", endsAt);
	}

	public static Map<String, Object> expired(String entitlement, Instant endedAt) {
		return subscription(entitlement, false, "expired", "will_not_renew", endedAt);
	}

	public static Map<String, Object> subscription(String entitlement, boolean givesAccess, String status, String renewal,
			Instant endsAt) {
		return Map.of("product_id", "prod_" + entitlement, "gives_access", givesAccess, "status", status, "auto_renewal_status", renewal,
				"current_period_ends_at", endsAt.toEpochMilli(), "ends_at", endsAt.toEpochMilli(), "store", "app_store", "management_url",
				"https://apps.apple.com/manage", "entitlements", Map.of("items", List.of(Map.of("lookup_key", entitlement))));
	}

	@Override
	Reply answer(Request request) {
		List<Map<String, Object>> found = this.customers.get(request.path().split("/")[5]);
		return (found == null) ? new Reply(404, Map.of("type", "resource_missing")) : new Reply(200, Map.of("items", found));
	}

}
