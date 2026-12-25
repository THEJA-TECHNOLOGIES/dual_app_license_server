package app.dual.dual_license_server.admin;

import static app.dual.dual_license_server.billing.BillingTestSupport.RAZORPAY;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import tools.jackson.databind.JsonNode;

import app.dual.dual_license_server.billing.PlanCatalog;
import app.dual.dual_license_server.billing.PlanPrice;
import app.dual.dual_license_server.billing.Plan;
import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.common.PlanProperties;
import app.dual.dual_license_server.user.User;

/** Prices: created through Razorpay or linked, deactivated, and which one the public list shows. */
class AdminPriceTests extends BillingTestBase {

	@Autowired
	PlanCatalog catalog;

	/** A new paid Personal plan without prices. */
	String newPlan() {
		String code = "personal_" + Ids.newId().replace("-", "");
		this.mongo.insert(new Plan(code, User.Edition.PERSONAL, "Priced",
				new PlanProperties.Plan(1, 2, true, true, false, 0, 0, 0), true, 1, null, true, CLOCK.instant(), "test")).block();
		this.catalog.reload().block();
		return code;
	}

	static Map<String, Object> price(String region, String period, String currency, long rupees, String totpCode) {
		Map<String, Object> body = stepUp(totpCode);
		body.putAll(Map.of("region", region, "period", period, "currency", currency, "amount", rupees));
		return body;
	}

	static Map<String, Object> link(String razorpayPlanId, String region, String totpCode) {
		Map<String, Object> body = stepUp(totpCode);
		body.putAll(Map.of("razorpayPlanId", razorpayPlanId, "region", region));
		return body;
	}

	static String uri(String planCode) {
		return "/admin/v1/plans/" + planCode + "/prices";
	}

	/** Creates a price and returns its id. */
	String created(Signed staff, String planCode, String region, String period, long rupees) {
		return JsonPath.read(body(post(uri(planCode), staff, price(region, period, "INR", rupees, nextCode(staff.secret())))), "$.id");
	}

	/** {@code monthly} or {@code yearly} of the plan in the public list; null when it has no price. */
	Map<String, Object> publicPrice(String planCode, String region, String period) {
		String body = body(this.client.get().uri("/v1/plans?region=" + region).exchange());
		List<Map<String, Object>> found = JsonPath.read(body, "$[?(@.code=='" + planCode + "')]." + period);
		assertThat(found).hasSize(1);
		return found.getFirst();
	}

	long pricesOf(String planCode) {
		return this.mongo.count(Query.query(Criteria.where("planCode").is(planCode)), PlanPrice.class).block();
	}

	@Test
	void creatingAPriceCreatesTheRazorpayPlanInPaise() {
		Signed finance = signedIn(StaffRole.FINANCE);
		String code = newPlan();
		post(uri(code), finance, price("in", "MONTHLY", "inr", 50, nextCode(finance.secret()))).expectStatus().isCreated()
			.expectBody().jsonPath("$.amount").isEqualTo(5000).jsonPath("$.currency").isEqualTo("INR").jsonPath("$.region").isEqualTo("IN");
		JsonNode sent = RAZORPAY.requests("POST", "/v1/plans").getFirst().json();
		assertThat(sent.path("period").asString()).isEqualTo("monthly");
		assertThat(sent.path("interval").asInt()).isEqualTo(1);
		assertThat(sent.path("item").path("name").asString()).isEqualTo("dual_app_" + code);
		assertThat(sent.path("item").path("amount").asLong()).isEqualTo(5000);
		assertThat(sent.path("item").path("currency").asString()).isEqualTo("INR");
		assertThat(sent.path("notes").path("planCode").asString()).isEqualTo(code);
	}

	@Test
	void otherCurrenciesFreePlansAndMissingRightsAreRefusedBeforeRazorpay() {
		Signed finance = signedIn(StaffRole.FINANCE);
		Signed support = signedIn(StaffRole.SUPPORT);
		String code = newPlan();
		post(uri(code), finance, price("US", "MONTHLY", "USD", 1, nextCode(finance.secret()))).expectStatus().isBadRequest();
		post(uri("personal_free"), finance, price("IN", "MONTHLY", "INR", 1, nextCode(finance.secret()))).expectStatus().isBadRequest();
		problem(post(uri("personal_none"), finance, price("IN", "MONTHLY", "INR", 1, nextCode(finance.secret()))), 404, "plan-not-found");
		problem(post(uri(code), finance, price("IN", "MONTHLY", "INR", 1, "000000")), 401, "step-up-required");
		problem(post(uri(code), support, price("IN", "MONTHLY", "INR", 1, nextCode(support.secret()))), 403, "admin-role-required");
		assertThat(RAZORPAY.requests()).isEmpty();
		assertThat(pricesOf(code)).isZero();
	}

	@Test
	void aRazorpayFailureIs502AndStoresNothing() {
		Signed finance = signedIn(StaffRole.FINANCE);
		String code = newPlan();
		RAZORPAY.fail("POST", "/v1/plans", 400, "Amount too small");
		post(uri(code), finance, price("IN", "MONTHLY", "INR", 50, nextCode(finance.secret()))).expectStatus().isEqualTo(502)
			.expectBody().jsonPath("$.type").isEqualTo("/problems/payment-provider-error").jsonPath("$.detail").isEqualTo("Amount too small");
		RAZORPAY.reset();
		RAZORPAY.dropConnection("POST", "/v1/plans");
		problem(post(uri(code), finance, price("IN", "MONTHLY", "INR", 50, nextCode(finance.secret()))), 502, "payment-provider-error");
		assertThat(pricesOf(code)).isZero();
	}

	@Test
	void linkingReadsThePlanFromRazorpayOnce() {
		Signed finance = signedIn(StaffRole.FINANCE);
		String code = newPlan();
		String yearly = RAZORPAY.addPlan("yearly", 149_000, "INR");
		assertThat(body(get("/admin/v1/razorpay/plans", finance))).contains(yearly);
		post(uri(code) + "/link", finance, link(yearly, "IN", nextCode(finance.secret()))).expectStatus().isCreated()
			.expectBody().jsonPath("$.period").isEqualTo("YEARLY").jsonPath("$.amount").isEqualTo(149_000)
			.jsonPath("$.razorpayPlanId").isEqualTo(yearly);
		assertThat(body(get("/admin/v1/razorpay/plans", finance))).doesNotContain(yearly);
		post(uri(code) + "/link", finance, link(yearly, "IN", nextCode(finance.secret()))).expectStatus().isBadRequest();
		post(uri(code) + "/link", finance, link(RAZORPAY.addPlan("weekly", 100, "INR"), "IN", nextCode(finance.secret())))
			.expectStatus().isBadRequest();
		problem(post(uri(code) + "/link", finance, link("plan_unknown", "IN", nextCode(finance.secret()))), 502, "payment-provider-error");
		assertThat(pricesOf(code)).isEqualTo(1);
	}

	@Test
	void theNewestActivePriceWinsUntilItIsDeactivated() {
		Signed finance = signedIn(StaffRole.FINANCE);
		String code = newPlan();
		created(finance, code, "IN", "MONTHLY", 50);
		String newer = created(finance, code, "IN", "MONTHLY", 60);
		assertThat(publicPrice(code, "IN", "monthly")).containsEntry("amount", 6000);
		post(uri(code) + "/" + newer + "/deactivate", finance, reason()).expectStatus().isOk()
			.expectBody().jsonPath("$.active").isEqualTo(false);
		assertThat(publicPrice(code, "IN", "monthly")).containsEntry("amount", 5000);
		problem(post(uri(code) + "/no-such-price/deactivate", finance, reason()), 404, "price-not-found");
	}

	@Test
	void aRegionWithoutAPriceFallsBackToTheUsElseNull() {
		Signed finance = signedIn(StaffRole.FINANCE);
		String code = newPlan();
		created(finance, code, "IN", "MONTHLY", 50);
		assertThat(publicPrice(code, "DE", "monthly")).isNull();
		created(finance, code, "US", "MONTHLY", 90);
		assertThat(publicPrice(code, "DE", "monthly")).containsEntry("region", "US").containsEntry("amount", 9000);
		assertThat(publicPrice(code, "in", "monthly")).containsEntry("region", "IN").containsEntry("amount", 5000);
		assertThat(publicPrice(code, "nowhere", "monthly")).containsEntry("region", "US");
		assertThat(publicPrice(code, "IN", "yearly")).isNull();
	}

	@Test
	void coverageListsWhatHasNoActivePrice() {
		Signed viewer = signedIn(StaffRole.VIEWER);
		String code = newPlan();
		created(signedIn(StaffRole.OWNER), code, "IN", "MONTHLY", 50);
		String body = body(get("/admin/v1/plans/coverage", viewer));
		List<Map<String, Object>> missing = JsonPath.read(body, "$[?(@.planCode=='" + code + "')].missing[*]");
		assertThat(missing).contains(Map.of("region", "IN", "period", "YEARLY"), Map.of("region", "US", "period", "MONTHLY"),
				Map.of("region", "US", "period", "YEARLY")).doesNotContain(Map.of("region", "IN", "period", "MONTHLY"));
		assertThat((List<?>) JsonPath.read(body, "$[?(@.planCode=='personal_free')]")).isEmpty();
	}

}
