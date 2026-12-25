package app.dual.dual_license_server.admin;

import static app.dual.dual_license_server.auth.AuthTestSupport.randomEmail;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ApplicationContext;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import app.dual.dual_license_server.billing.Plan;
import app.dual.dual_license_server.billing.PlanCatalog;
import app.dual.dual_license_server.business.AuditEvent;
import app.dual.dual_license_server.business.Business;
import app.dual.dual_license_server.common.PlanProperties;
import app.dual.dual_license_server.user.User;
import app.dual.dual_license_server.user.UserActivityDay;

/** daily_stats: counts for seeded data (as differences, the database is shared), one document per day, the manual snapshot. */
class DailyStatsTests extends AdminTestBase {

	@Autowired
	DailyStatsService stats;

	@Autowired
	ApplicationContext context;

	@Autowired
	PlanCatalog catalog;

	static long get(Map<String, Long> counts, String key) {
		return counts.getOrDefault(key, 0L);
	}

	static long version(DailyStats.Edition edition, String version) {
		return edition.devicesByAppVersion().stream().filter(c -> c.key().equals(version)).mapToLong(DailyStats.Count::count).sum();
	}

	void putPersonalAccount(AppUser user, int order) {
		this.client.put().uri("/v1/linked-accounts/" + UUID.randomUUID()).headers(h -> h.setBearerAuth(user.access()))
			.bodyValue(Map.of("label", "Work " + order, "type", "WHATSAPP", "identifier", "+91981234567" + order, "order", order,
					"version", 1))
			.exchange().expectStatus().is2xxSuccessful();
	}

	@Test
	void countsForSeededData() {
		LocalDate day = LocalDate.of(2001, 1, 1);
		DailyStats before = this.stats.compute(day, false).block();

		AppUser free = appUser(randomEmail());
		putPersonalAccount(free, 0);
		putPersonalAccount(free, 1);
		AppUser plus = appUser(randomEmail());
		this.mongo.updateFirst(Query.query(Criteria.where("_id").is(plus.userId())), new Update().set("planCode", "plus"), User.class)
			.block();
		AppUser owner = businessOwner();
		String businessId = this.mongo.findById(owner.userId(), User.class).block().businessId();
		String code = "business_" + UUID.randomUUID();
		this.mongo.insert(new Plan(code, User.Edition.BUSINESS, "One per workspace",
				new PlanProperties.Plan(-1, -1, true, true, false, -1, 1, 0), true, 2, null, false, Instant.now(), "test")).block();
		this.catalog.reload().block();
		this.mongo.updateFirst(Query.query(Criteria.where("_id").is(businessId)), new Update().set("planCode", code), Business.class)
			.block();
		String workspace = JsonPath.read(this.client.post().uri("/v1/business/workspaces").headers(h -> h.setBearerAuth(owner.access()))
			.bodyValue(Map.of("name", "Client A")).exchange().expectStatus().isCreated().expectBody(String.class).returnResult()
			.getResponseBody(), "$.id");
		this.client.post().uri("/v1/business/workspaces/" + workspace + "/linked-accounts").headers(h -> h.setBearerAuth(owner.access()))
			.bodyValue(Map.of("label", "Sales", "type", "TELEGRAM", "identifier", "+919811111111")).exchange().expectStatus().isCreated();

		DailyStats after = this.stats.compute(day, false).block();
		assertThat(after.day()).isEqualTo("2001-01-01");
		assertThat(after.partial()).isFalse();
		DailyStats.Edition p0 = before.personal();
		DailyStats.Edition p1 = after.personal();
		assertThat(p1.users() - p0.users()).isEqualTo(2);
		assertThat(get(p1.usersByStatus(), "ACTIVE") - get(p0.usersByStatus(), "ACTIVE")).isEqualTo(2);
		assertThat(get(p1.usersByPlan(), "plus") - get(p0.usersByPlan(), "plus")).isEqualTo(1);
		assertThat(get(p1.payingUsersByPlan(), "plus") - get(p0.payingUsersByPlan(), "plus")).isEqualTo(1);
		assertThat(p1.payingUsersByPlan()).doesNotContainKey("free");
		assertThat(p1.devices() - p0.devices()).isEqualTo(2);
		assertThat(get(p1.devicesByPlatform(), "ANDROID") - get(p0.devicesByPlatform(), "ANDROID")).isEqualTo(2);
		assertThat(version(p1, "3.0.0") - version(p0, "3.0.0")).isEqualTo(2);
		assertThat(get(p1.linkedAccountsByType(), "WHATSAPP") - get(p0.linkedAccountsByType(), "WHATSAPP")).isEqualTo(2);
		assertThat(after.personalUsersAtLimit() - before.personalUsersAtLimit()).isEqualTo(1);

		DailyStats.Edition b0 = before.business();
		DailyStats.Edition b1 = after.business();
		assertThat(b1.users() - b0.users()).isEqualTo(1);
		assertThat(get(b1.payingUsersByPlan(), "business-pro") - get(b0.payingUsersByPlan(), "business-pro")).isEqualTo(1);
		assertThat(b1.devices() - b0.devices()).isEqualTo(1);
		assertThat(get(b1.linkedAccountsByType(), "TELEGRAM") - get(b0.linkedAccountsByType(), "TELEGRAM")).isEqualTo(1);
		assertThat(get(after.businesses().byStatus(), "ACTIVE") - get(before.businesses().byStatus(), "ACTIVE")).isEqualTo(1);
		assertThat(after.businesses().seatsBought() - before.businesses().seatsBought()).isEqualTo(5);
		assertThat(after.businesses().seatsUsed() - before.businesses().seatsUsed()).isEqualTo(1);
		assertThat(after.businesses().workspaces() - before.businesses().workspaces()).isEqualTo(1);
		assertThat(after.businesses().workspacesAtLimit() - before.businesses().workspacesAtLimit()).isEqualTo(1);
	}

	@Test
	void deletedBusinessesAreNotCounted() {
		AppUser owner = businessOwner();
		String businessId = this.mongo.findOne(Query.query(Criteria.where("userId").is(owner.userId())),
				app.dual.dual_license_server.business.BusinessMember.class).block().businessId();
		DailyStats.Businesses before = this.stats.businesses(java.time.Instant.now()).block();
		this.mongo.updateFirst(Query.query(Criteria.where("_id").is(businessId)), Update.update("status", Business.Status.DELETED),
				Business.class).block();
		DailyStats.Businesses after = this.stats.businesses(java.time.Instant.now()).block();
		assertThat(after.byStatus()).doesNotContainKey("DELETED");
		assertThat(get(before.byStatus(), "ACTIVE") - get(after.byStatus(), "ACTIVE")).isEqualTo(1);
		assertThat(before.seatsBought() - after.seatsBought()).isEqualTo(5);
		// The dashboard reads the same numbers.
		Signed viewer = signedIn(StaffRole.VIEWER);
		get("/admin/v1/dashboard", viewer).expectStatus().isOk().expectBody().jsonPath("$.business.businessesByStatus.DELETED")
			.doesNotExist();
	}

	@Test
	void oneDocumentPerDayAndASecondWriteIsSkipped() {
		LocalDate day = LocalDate.of(2001, 2, 1);
		this.stats.write(day).block();
		DailyStats first = this.mongo.findById(day.toString(), DailyStats.class).block();
		this.stats.write(day).block();
		DailyStats again = this.mongo.findById(day.toString(), DailyStats.class).block();
		assertThat(again.createdAt()).isEqualTo(first.createdAt());
		assertThat(this.mongo.count(Query.query(Criteria.where("_id").is(day.toString())), DailyStats.class).block()).isEqualTo(1);
	}

	@Test
	void fillYesterdayWritesItOnce() {
		LocalDate yesterday = this.stats.yesterday();
		this.mongo.remove(Query.query(Criteria.where("_id").is(yesterday.toString())), DailyStats.class).block();
		this.stats.fillYesterday().block();
		DailyStats written = this.mongo.findById(yesterday.toString(), DailyStats.class).block();
		assertThat(written.partial()).isFalse();
		this.stats.fillYesterday().block();
		assertThat(this.mongo.findById(yesterday.toString(), DailyStats.class).block().createdAt()).isEqualTo(written.createdAt());
	}

	@Test
	void manualSnapshotIsPartialAuditedAndReplacedByTheNightlyWrite() {
		String today = LocalDate.ofInstant(CLOCK.instant(), UserActivityDay.ACTIVITY_ZONE).toString();
		post("/admin/v1/analytics/snapshot", signedIn(StaffRole.SUPPORT), reason()).expectStatus().isForbidden();
		post("/admin/v1/analytics/snapshot", signedIn(StaffRole.OWNER), reason()).expectStatus().isOk().expectBody()
			.jsonPath("$.day").isEqualTo(today)
			.jsonPath("$.partial").isEqualTo(true);
		assertThat(this.mongo.findById(today, DailyStats.class).block().partial()).isTrue();
		assertThat(this.mongo.exists(Query.query(Criteria.where("action").is("analytics.snapshot").and("targetId").is(today)),
				AuditEvent.class).block()).isTrue();

		this.stats.write(LocalDate.parse(today)).block();
		assertThat(this.mongo.findById(today, DailyStats.class).block().partial()).isFalse();
	}

	@Test
	void schedulingIsOffInTestsAndOnByDefault() {
		assertThat(this.context.getBeanProvider(NightlyStatsJob.class).getIfAvailable()).isNull();
		ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(NightlyStatsJob.class)
			.withBean(DailyStatsService.class, () -> Mockito.mock(DailyStatsService.class));
		runner.run(context -> assertThat(context).hasSingleBean(NightlyStatsJob.class));
		runner.withPropertyValues("app.analytics.nightly-enabled=false")
			.run(context -> assertThat(context).doesNotHaveBean(NightlyStatsJob.class));
	}

}
