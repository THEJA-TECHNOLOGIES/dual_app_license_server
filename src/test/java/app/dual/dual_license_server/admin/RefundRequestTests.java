package app.dual.dual_license_server.admin;

import static app.dual.dual_license_server.billing.BillingTestSupport.RAZORPAY;
import static app.dual.dual_license_server.billing.BillingTestSupport.payment;
import static app.dual.dual_license_server.billing.BillingTestSupport.razorpay;
import static app.dual.dual_license_server.billing.BillingTestSupport.until;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.test.context.TestPropertySource;

import app.dual.dual_license_server.business.AuditEvent;
import app.dual.dual_license_server.common.Ids;

/** A Business asks Theja support for a refund. */
@TestPropertySource(properties = "app.mail.support-email=support@theja.in")
class RefundRequestTests extends BillingTestBase {

	private static final String BILLING = "/v1/business/billing";

	@Test
	void supportIsEmailedAtMostFiveTimesADayAndRazorpayNotCalled() {
		AppUser owner = businessOwner();
		String sub = JsonPath.read(body(post(BILLING + "/subscription", owner,
				Map.of("planCode", "business_plus", "period", "MONTHLY", "seats", 5))), "$.subscriptionId");
		String razorpayPaymentId = "pay_" + Ids.newId();
		razorpay(this.client, "subscription.charged", sub, until(inDays(30)), payment(razorpayPaymentId, sub, "captured", 99500));
		String paymentId = JsonPath.read(body(get(BILLING, owner)), "$.payments[0].id");
		RAZORPAY.reset();

		String uri = BILLING + "/refund-request";
		post(uri, owner, Map.of("paymentId", paymentId, "reason", "Too short")).expectStatus().isBadRequest();
		problem(post(uri, owner, Map.of("paymentId", "nope", "reason", "Bought too many seats")), 404, "payment-not-found");
		problem(post(uri, businessOwner(), Map.of("paymentId", paymentId, "reason", "Not my Business")), 404, "payment-not-found");
		problem(post(uri, personal(), Map.of("paymentId", paymentId, "reason", "No Business at all")), 403, "business-role-required");
		for (int i = 0; i < 5; i++) {
			post(uri, owner, Map.of("paymentId", paymentId, "reason", "Bought too many seats")).expectStatus().isAccepted();
		}
		problem(post(uri, owner, Map.of("paymentId", paymentId, "reason", "Bought too many seats")), 429, "rate-limited");
		emailed("support@theja.in", "refund-request " + razorpayPaymentId, 5);
		assertThat(this.mongo.count(Query.query(Criteria.where("action").is("refund.request").and("targetId").is(paymentId)
			.and("reason").is("Bought too many seats")), AuditEvent.class).block()).isEqualTo(5);
		assertThat(RAZORPAY.requests()).isEmpty();
	}

}
