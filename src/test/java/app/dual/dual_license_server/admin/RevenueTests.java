package app.dual.dual_license_server.admin;

import static app.dual.dual_license_server.billing.BillingTestSupport.priceId;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;

import app.dual.dual_license_server.billing.BillingEvent;
import app.dual.dual_license_server.billing.BillingPeriod;
import app.dual.dual_license_server.billing.Payment;
import app.dual.dual_license_server.billing.Refund;
import app.dual.dual_license_server.billing.Subscription;
import app.dual.dual_license_server.billing.Subscription.OwnerType;
import app.dual.dual_license_server.billing.Subscription.Source;
import app.dual.dual_license_server.billing.Subscription.Status;
import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.user.UserActivityDay;

/** Revenue figures: MRR, overdue, and the revenue tab over dates no other test uses. */
class RevenueTests extends BillingTestBase {

	static Instant ist(String dateTime) {
		return LocalDateTime.parse(dateTime).atZone(UserActivityDay.ACTIVITY_ZONE).toInstant();
	}

	Subscription insert(OwnerType ownerType, Source source, String plan, BillingPeriod period, int seats, Status status, Instant createdAt,
			Instant endedAt) {
		return this.mongo.insert(Subscription.builder().id(Ids.newId()).ownerType(ownerType).ownerId(Ids.newId()).source(source)
			.externalId("ext_" + Ids.newId()).planCode(plan)
			.razorpayPlanId((source == Source.RAZORPAY) ? priceId(plan, "IN", period) : null).period(period).region("IN").seats(seats)
			.status(status).createdAt(createdAt).updatedAt(createdAt).planEndedAt(endedAt).build()).block();
	}

	Payment paid(Subscription sub, long amount, String at) {
		return this.mongo.insert(Payment.builder().id(Ids.newId()).subscriptionId(sub.id()).ownerType(sub.ownerType()).ownerId(sub.ownerId())
			.razorpayPaymentId("pay_" + Ids.newId()).amount(amount).currency("INR").status("captured").paidAt(ist(at)).build()).block();
	}

	String tab(Signed s, String tab, String query) {
		return body(get("/admin/v1/analytics/" + tab + "?" + query, s));
	}

	static long number(String body, String path) {
		return ((Number) JsonPath.read(body, path)).longValue();
	}

	static List<Integer> values(String body, String series) {
		return JsonPath.read(body, "$.series." + series + "[*].value");
	}

	@Test
	void mrrCountsActiveRazorpaySubscriptionsByMonth() {
		Signed owner = signedIn(StaffRole.OWNER);
		String before = body(get("/admin/v1/dashboard", owner));
		String businessesBefore = tab(owner, "businesses", "");
		Instant now = CLOCK.instant();
		insert(OwnerType.BUSINESS, Source.RAZORPAY, "business_plus", BillingPeriod.YEARLY, 5, Status.ACTIVE, now, null);
		insert(OwnerType.USER, Source.RAZORPAY, "personal_plus", BillingPeriod.MONTHLY, 1, Status.ACTIVE, now, null);
		insert(OwnerType.USER, Source.RAZORPAY, "personal_plus", BillingPeriod.MONTHLY, 1, Status.PENDING, now, null);
		insert(OwnerType.USER, Source.REVENUECAT, "personal_pro", BillingPeriod.MONTHLY, 1, Status.ACTIVE, now, null);
		insert(OwnerType.USER, Source.COMPLIMENTARY, "personal_pro", null, 1, Status.ACTIVE, now, null);
		event("subscription.pending", "sub_" + Ids.newId(), java.util.Map.of());
		String after = body(get("/admin/v1/dashboard", owner));
		long yearlyBusiness = 199000L * 5 / 12;
		assertThat(number(after, "$.money.mrr") - number(before, "$.money.mrr")).isEqualTo(yearlyBusiness + 5000);
		assertThat(number(after, "$.money.failedRenewals") - number(before, "$.money.failedRenewals")).isEqualTo(1);
		assertThat(number(tab(owner, "businesses", ""), "$.metrics.businessMrr") - number(businessesBefore, "$.metrics.businessMrr"))
			.isEqualTo(yearlyBusiness);
		assertThat(number(tab(owner, "overview", ""), "$.metrics.mrr")).isEqualTo(number(after, "$.money.mrr"));
		assertThat((Object) JsonPath.read(tab(signedIn(StaffRole.VIEWER), "overview", ""), "$.metrics.mrr")).isNull();
	}

	@Test
	void theRevenueTabAddsUpPaymentsOwnersAndRefunds() {
		Subscription monthly = insert(OwnerType.USER, Source.RAZORPAY, "personal_plus", BillingPeriod.MONTHLY, 1, Status.CANCELLED,
				ist("2021-01-10T10:00"), ist("2021-03-10T10:00"));
		Subscription yearly = insert(OwnerType.BUSINESS, Source.RAZORPAY, "business_plus", BillingPeriod.YEARLY, 1, Status.ACTIVE,
				ist("2021-02-05T10:00"), null);
		insert(OwnerType.USER, Source.REVENUECAT, "personal_pro", BillingPeriod.MONTHLY, 1, Status.ACTIVE, ist("2021-02-20T10:00"), null);
		paid(monthly, 5000, "2021-01-10T10:00");
		Payment second = paid(monthly, 5000, "2021-02-10T10:00");
		paid(yearly, 199000, "2021-02-05T10:00");
		this.mongo.insert(Refund.builder().id(Ids.newId()).paymentId(second.id()).razorpayRefundId("rfnd_" + Ids.newId()).amount(2000)
			.currency("INR").status(Refund.Status.PROCESSED).createdAt(ist("2021-02-11T10:00")).processedAt(ist("2021-02-12T10:00"))
			.build()).block();
		this.mongo.insert(new BillingEvent("evt_" + Ids.newId(), Source.RAZORPAY, "subscription.pending", "{}", ist("2021-02-15T10:00"),
				ist("2021-02-15T10:00"), null, null)).block();

		Signed finance = signedIn(StaffRole.FINANCE);
		String range = "from=2021-01-01&to=2021-03-31&groupBy=month";
		String all = tab(finance, "revenue", range);
		assertThat(number(all, "$.metrics.revenue")).isEqualTo(209000);
		assertThat(number(all, "$.metrics.arpu")).isEqualTo(104500);
		assertThat(number(all, "$.metrics.renewals")).isEqualTo(1);
		assertThat(number(all, "$.metrics.failedRenewals")).isEqualTo(1);
		assertThat(number(all, "$.metrics.refunds")).isEqualTo(2000);
		assertThat(number(all, "$.metrics.churnedMrr")).isEqualTo(5000);
		assertThat(values(all, "mrr")).containsExactly(5000, 5000 + 199000 / 12, 199000 / 12);
		assertThat(values(all, "revenue")).containsExactly(5000, 204000, 0);
		assertThat(values(all, "newPaidOwners")).containsExactly(1, 2, 0);
		assertThat(values(all, "churnedPaidOwners")).containsExactly(0, 0, 1);
		assertThat(values(all, "refunds")).containsExactly(0, 2000, 0);

		String business = tab(finance, "revenue", range + "&edition=BUSINESS&plan=business_plus");
		assertThat(values(business, "revenue")).containsExactly(0, 199000, 0);
		assertThat(number(business, "$.metrics.refunds")).isZero();
		assertThat((List<String>) JsonPath.read(business, "$.ignoredFilters.edition")).contains("failedRenewals").doesNotContain("mrr");
	}

}
