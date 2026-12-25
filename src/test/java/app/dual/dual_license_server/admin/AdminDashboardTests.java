package app.dual.dual_license_server.admin;

import static app.dual.dual_license_server.auth.AuthTestSupport.randomEmail;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import com.jayway.jsonpath.JsonPath;
import com.jayway.jsonpath.PathNotFoundException;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;

import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.device.Device.Platform;
import app.dual.dual_license_server.linkedaccount.LinkedAccount;
import app.dual.dual_license_server.report.SiteFailure;
import app.dual.dual_license_server.user.ProductEvent;
import app.dual.dual_license_server.user.User;
import app.dual.dual_license_server.user.UserActivityDay;

/** The Theja Admin dashboard: Personal/Business split (as differences: the database is shared), latest problems, money. */
class AdminDashboardTests extends AdminTestBase {

	String dashboard(Signed staff) {
		return get("/admin/v1/dashboard", staff).expectStatus().isOk().expectBody(String.class).returnResult().getResponseBody();
	}

	static long number(String body, String path) {
		try {
			Object value = JsonPath.read(body, path);
			return (value == null) ? 0 : ((Number) value).longValue();
		}
		catch (PathNotFoundException ex) {
			return 0;
		}
	}

	static long delta(String before, String after, String path) {
		return number(after, path) - number(before, path);
	}

	void awaitActivity(String... userIds) throws InterruptedException {
		long deadline = System.nanoTime() + 5_000_000_000L;
		while (this.mongo.count(Query.query(Criteria.where("userId").in((Object[]) userIds)), UserActivityDay.class).block() < userIds.length) {
			assertThat(System.nanoTime()).as("activity rows within 5s").isLessThan(deadline);
			Thread.sleep(50);
		}
	}

	@Test
	void personalAndBusinessAreSplit() throws InterruptedException {
		Signed viewer = signedIn(StaffRole.VIEWER);
		String before = dashboard(viewer);
		AppUser personal = appUser(randomEmail());
		AppUser owner = businessOwner();
		awaitActivity(personal.userId(), owner.userId());
		String after = dashboard(viewer);

		for (String edition : List.of("personal", "business")) {
			assertThat(delta(before, after, "$." + edition + ".usersTotal")).as(edition).isEqualTo(1);
			assertThat(delta(before, after, "$." + edition + ".newToday")).as(edition).isEqualTo(1);
			assertThat(delta(before, after, "$." + edition + ".newLast7Days")).as(edition).isEqualTo(1);
			assertThat(delta(before, after, "$." + edition + ".dau")).as(edition).isEqualTo(1);
			assertThat(delta(before, after, "$." + edition + ".activeAppDevices")).as(edition).isEqualTo(1);
		}
		assertThat(delta(before, after, "$.business.payingUsersByPlan['business-pro']")).isEqualTo(1);
		assertThat(delta(before, after, "$.business.businessesByStatus.ACTIVE")).isEqualTo(1);
		assertThat(delta(before, after, "$.business.seatsBought")).isEqualTo(5);
		assertThat(delta(before, after, "$.business.seatsUsed")).isEqualTo(1);
		assertThat((Map<String, Object>) JsonPath.read(after, "$.personal.payingUsersByPlan")).doesNotContainKey("free");
	}

	@Test
	void latestProblemsAndMoney() {
		String domain = "broken-" + Ids.newId().substring(24) + ".example.com";
		Instant now = CLOCK.instant();
		for (int i = 0; i < 200; i++) {
			this.mongo.insert(new SiteFailure(Ids.newId(), "u" + (i % 3), null, LinkedAccount.Type.WHATSAPP, domain,
					SiteFailure.Kind.LOAD_ERROR, null, Platform.ANDROID, null, "3.0.0", null, now, now)).block();
		}
		Signed support = signedIn(StaffRole.SUPPORT);
		String before = dashboard(support);
		String today = LocalDate.ofInstant(CLOCK.instant(), UserActivityDay.ACTIVITY_ZONE).toString();
		this.mongo.insert(new ProductEvent(Ids.newId(), Ids.newId(), ProductEvent.Type.DEVICE_LIMIT_HIT, "DEVICES", null,
				User.Edition.PERSONAL, today, now)).block();
		this.mongo.insert(new ProductEvent(Ids.newId(), Ids.newId(), ProductEvent.Type.PLAN_LIMIT_HIT, "LINKED_ACCOUNTS", null,
				User.Edition.PERSONAL, today, now)).block();
		this.mongo.insert(new ProductEvent(Ids.newId(), Ids.newId(), ProductEvent.Type.PLAN_LIMIT_HIT, "LINKED_ACCOUNTS", null,
				User.Edition.PERSONAL, LocalDate.parse(today).minusDays(1).toString(), now)).block();
		String after = dashboard(support);

		assertThat((List<String>) JsonPath.read(after, "$.latestProblems.failingDomains[*].domain")).contains(domain).hasSizeLessThanOrEqualTo(5);
		assertThat((List<Integer>) JsonPath.read(after, "$.latestProblems.failingDomains[?(@.domain == '" + domain + "')].users"))
			.containsExactly(3);
		assertThat(delta(before, after, "$.latestProblems.deviceLimitHitsToday")).isEqualTo(1);
		assertThat(delta(before, after, "$.latestProblems.planLimitHitsToday")).isEqualTo(1);
		assertThat((Object) JsonPath.read(after, "$.money")).isNull();

		String owner = dashboard(signedIn(StaffRole.OWNER));
		assertThat((Object) JsonPath.read(owner, "$.money")).isNotNull();
		for (String field : List.of("mrr", "failedRenewals", "overdueInvoices")) {
			assertThat((Object) JsonPath.read(owner, "$.money." + field)).as(field).isNotNull();
		}
		for (String field : List.of("churnedMrr", "latestPayments")) {
			assertThat((Object) JsonPath.read(owner, "$.money." + field)).as(field).isNull();
		}
		assertThat((Object) JsonPath.read(dashboard(signedIn(StaffRole.FINANCE)), "$.money")).isNotNull();
	}

}
