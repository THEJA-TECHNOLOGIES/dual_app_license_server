package app.dual.dual_license_server.admin;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;

import app.dual.dual_license_server.business.AuditEvent;
import app.dual.dual_license_server.business.Business;
import app.dual.dual_license_server.business.BusinessMember;
import app.dual.dual_license_server.business.BusinessRole;
import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.device.Device;
import app.dual.dual_license_server.device.Device.Platform;
import app.dual.dual_license_server.linkedaccount.LinkedAccount;
import app.dual.dual_license_server.user.Identity;
import app.dual.dual_license_server.user.ProductEvent;
import app.dual.dual_license_server.user.User;
import app.dual.dual_license_server.user.UserActivityDay;

/**
 * Analytics tabs on a small data set seeded in March and April 2020, which no other test touches,
 * so the answers are known: u1 (Personal free, email, 2 Mar), u2 (Personal plus, Google, 00:30 IST
 * on 3 Mar = 2 Mar UTC), u3 (Business pro, Apple, 9 Mar), u4 (Personal free, deleted 5 Apr).
 */
class AdminAnalyticsTests extends AdminTestBase {

	static boolean seeded;

	static String u1;

	static String u2;

	static String u3;

	static Instant ist(String dateTime) {
		return LocalDateTime.parse(dateTime).atZone(UserActivityDay.ACTIVITY_ZONE).toInstant();
	}

	static DailyStats.Edition edition(long users, String plan, long onPlan, long android, long ios, long accounts) {
		return new DailyStats.Edition(users, Map.of("ACTIVE", users), Map.of("free", users - onPlan, plan, onPlan), Map.of(plan, onPlan),
				android + ios, Map.of("ANDROID", android, "IOS", ios), List.of(new DailyStats.Count("3.0.0", android + ios)), accounts,
				Map.of("WHATSAPP", accounts));
	}

	User user(String createdAt, User.Edition edition, String plan, Identity.Provider... providers) {
		String id = Ids.newId();
		Instant created = ist(createdAt);
		this.mongo.insert(new User(id, "a-" + id + "@example.com", User.Status.ACTIVE, plan, created, null, "Seeded", edition, null, null,
				null, null, null, null)).block();
		for (int i = 0; i < providers.length; i++) {
			this.mongo.insert(new Identity(Ids.newId(), id, providers[i], "s-" + Ids.newId(), created.plusSeconds(i))).block();
		}
		return this.mongo.findById(id, User.class).block();
	}

	void active(String userId, String day, User.Edition edition, Platform platform) {
		this.mongo.insert(new UserActivityDay(Ids.newId(), userId, day, platform, "3.0.0", Instant.now(), edition, null)).block();
	}

	void event(String userId, ProductEvent.Type type, String day, User.Edition edition) {
		this.mongo.insert(new ProductEvent(Ids.newId(), userId, type, "X", Platform.ANDROID, edition, day, Instant.now())).block();
	}

	@BeforeEach
	void seed() {
		if (seeded) {
			return;
		}
		seeded = true;
		u1 = user("2020-03-02T10:00", User.Edition.PERSONAL, "free", Identity.Provider.EMAIL).id();
		u2 = user("2020-03-03T00:30", User.Edition.PERSONAL, "plus", Identity.Provider.GOOGLE, Identity.Provider.EMAIL).id();
		u3 = user("2020-03-09T12:00", User.Edition.BUSINESS, "business-pro", Identity.Provider.APPLE).id();
		User u4 = user("2020-04-01T09:00", User.Edition.PERSONAL, "free", Identity.Provider.EMAIL);
		this.mongo.save(u4.withStatus(User.Status.DELETED).withDeletedAt(ist("2020-04-05T09:00"))).block();

		active(u1, "2020-03-02", User.Edition.PERSONAL, Platform.ANDROID);
		active(u1, "2020-03-03", User.Edition.PERSONAL, Platform.ANDROID);
		active(u1, "2020-03-09", User.Edition.PERSONAL, Platform.ANDROID);
		active(u1, "2020-04-01", User.Edition.PERSONAL, Platform.ANDROID);
		active(u2, "2020-03-04", User.Edition.PERSONAL, Platform.IOS);
		active(u3, "2020-03-09", User.Edition.BUSINESS, Platform.ANDROID);
		active(u4.id(), "2020-04-01", null, Platform.ANDROID);

		event(u1, ProductEvent.Type.DEVICE_LIMIT_HIT, "2020-03-03", User.Edition.PERSONAL);
		event(u3, ProductEvent.Type.DEVICE_LIMIT_HIT, "2020-03-10", User.Edition.BUSINESS);
		event(u1, ProductEvent.Type.PLAN_LIMIT_HIT, "2020-03-05", User.Edition.PERSONAL);
		event(u1, ProductEvent.Type.UPGRADE_VIEWED, "2020-03-05", User.Edition.PERSONAL);
		event(u2, ProductEvent.Type.UPGRADE_VIEWED, "2020-03-06", User.Edition.PERSONAL);

		this.mongo.insert(LinkedAccount.builder().id(Ids.newId()).userId(u1).label("Mine").type(LinkedAccount.Type.WHATSAPP)
			.createdAt(ist("2020-03-02T11:00")).updatedAt(ist("2020-03-02T11:00")).build()).block();
		this.mongo.insert(LinkedAccount.builder().id(Ids.newId()).businessId("b-" + u3).workspaceId("w-" + u3).addedBy(u3).label("Work")
			.type(LinkedAccount.Type.TELEGRAM).createdAt(ist("2020-03-09T13:00")).updatedAt(ist("2020-03-09T13:00")).build()).block();
		this.mongo.insert(new Device(Ids.newId(), u2, "i-" + u2, Platform.IOS, "iPhone", "3.0.0", ist("2020-03-03T01:00"), null,
				ist("2020-03-04T10:00"), "17", null, null, null)).block();
		this.mongo.insert(new Business("b-" + u3, "Seeded Co", null, null, null, null, null, null, null, null, null, null, null, null, u3,
				"business-pro", 5, Business.Status.ACTIVE, null, ist("2020-03-09T12:00"), ist("2020-03-09T12:00"), null, null, null, null)).block();
		// Deleted on the same day: never counted as a new Business.
		this.mongo.insert(new Business("d-" + u3, "Deleted Co", null, null, null, null, null, null, null, null, null, null, null, null, null,
				"business-pro", 5, Business.Status.DELETED, null, ist("2020-03-09T12:30"), ist("2020-03-09T12:30"), null, null, null,
				ist("2020-03-09T12:40"))).block();
		this.mongo.insert(new BusinessMember(Ids.newId(), "b-" + u3, u3, BusinessRole.OWNER, true, BusinessMember.Status.ACTIVE, null,
				null, ist("2020-03-09T12:00"), null)).block();
		this.mongo.insert(new AuditEvent(Ids.newId(), null, null, "Staff", null, "user.disable", "user", u2, null, null, null, "test",
				null, null, ist("2020-03-11T10:00"), AuditEvent.ActorType.STAFF, AuditEvent.Scope.THEJA)).block();

		this.mongo.insert(new DailyStats("2020-03-05", Instant.now(), false, edition(10, "plus", 1, 5, 3, 8),
				edition(2, "business-pro", 2, 2, 0, 4), 1, new DailyStats.Businesses(Map.of("ACTIVE", 1L), 5, 2, 2, 0))).block();
		this.mongo.insert(new DailyStats("2020-03-09", Instant.now(), false, edition(12, "plus", 2, 6, 4, 12),
				edition(3, "business-pro", 3, 3, 0, 6), 2, new DailyStats.Businesses(Map.of("ACTIVE", 1L, "SUSPENDED", 1L), 10, 3, 4, 1)))
			.block();
		this.mongo.insert(new DailyStats("2020-04-15", Instant.now(), false, edition(20, "plus", 4, 10, 6, 30),
				edition(5, "business-pro", 5, 5, 0, 10), 3, new DailyStats.Businesses(Map.of("ACTIVE", 2L), 10, 5, 5, 1))).block();
	}

	WebTestClient.ResponseSpec tab(Signed staff, String tab, String query) {
		return get("/admin/v1/analytics/" + tab + "?" + query, staff);
	}

	String body(Signed staff, String tab, String query) {
		return tab(staff, tab, query).expectStatus().isOk().expectBody(String.class).returnResult().getResponseBody();
	}

	static Object read(String body, String path) {
		return JsonPath.read(body, path);
	}

	static List<Object> values(String body, String series) {
		return JsonPath.read(body, "$.series." + series + "[*].value");
	}

	@Test
	void overviewAtADayBoundaryAndWithFilters() {
		Signed viewer = signedIn(StaffRole.VIEWER);
		String all = body(viewer, "overview", "from=2020-03-01&to=2020-03-09");
		assertThat(read(all, "$.metrics.newUsers")).isEqualTo(3);
		assertThat(read(all, "$.metrics.dau")).isEqualTo(2);
		assertThat(read(all, "$.metrics.wau")).isEqualTo(3);
		assertThat(read(all, "$.metrics.mau")).isEqualTo(3);
		assertThat(read(all, "$.metrics.stickiness")).isEqualTo(0.6667);
		assertThat(read(all, "$.metrics.totalUsers")).isEqualTo(15);
		assertThat(read(all, "$.metrics.payingUsers")).isEqualTo(5);
		assertThat(read(all, "$.metrics.conversionToPaid")).isEqualTo(0.3333);
		assertThat(read(all, "$.metrics.snapshotDay")).isEqualTo("2020-03-09");
		assertThat(read(all, "$.metrics.mrr")).isNull();
		assertThat((Map<String, Object>) read(all, "$.ignoredFilters")).isEmpty();

		String dayBefore = body(viewer, "overview", "from=2020-03-01&to=2020-03-08");
		assertThat(read(dayBefore, "$.metrics.dau")).isEqualTo(0);
		assertThat(read(dayBefore, "$.metrics.wau")).isEqualTo(2);
		assertThat(read(dayBefore, "$.metrics.totalUsers")).isEqualTo(12);

		String personal = body(viewer, "overview", "from=2020-03-01&to=2020-03-09&edition=PERSONAL");
		assertThat(read(personal, "$.metrics.newUsers")).isEqualTo(2);
		assertThat(read(personal, "$.metrics.dau")).isEqualTo(1);
		assertThat(read(personal, "$.metrics.wau")).isEqualTo(2);
		assertThat(read(personal, "$.metrics.totalUsers")).isEqualTo(12);

		String plus = body(viewer, "overview", "from=2020-03-01&to=2020-03-09&plan=plus&platform=IOS");
		assertThat(read(plus, "$.metrics.newUsers")).isEqualTo(1);
		assertThat(read(plus, "$.metrics.payingUsers")).isEqualTo(2);
		assertThat(read(plus, "$.metrics.wau")).isEqualTo(1);
		assertThat((List<String>) read(plus, "$.ignoredFilters.plan")).contains("dau", "wau", "mau");
		assertThat((List<String>) read(plus, "$.ignoredFilters.platform")).contains("newUsers");
		assertThat(read(plus, "$.filters.plan")).isEqualTo("plus");
	}

	@Test
	void signUpsUseIstDays() {
		Signed viewer = signedIn(StaffRole.VIEWER);
		assertThat(read(body(viewer, "overview", "from=2020-03-02&to=2020-03-02"), "$.metrics.newUsers")).isEqualTo(1);
		assertThat(read(body(viewer, "overview", "from=2020-03-03&to=2020-03-03"), "$.metrics.newUsers")).isEqualTo(1);
	}

	@Test
	void growthByWeekAndMonth() {
		Signed viewer = signedIn(StaffRole.VIEWER);
		String weeks = body(viewer, "growth", "from=2020-03-02&to=2020-03-15&groupBy=week");
		assertThat((List<String>) read(weeks, "$.series.signUps[*].period")).containsExactly("2020-03-02", "2020-03-09");
		assertThat(values(weeks, "signUps")).containsExactly(2, 1);
		assertThat(read(weeks, "$.series.signUpsByMethod[0].EMAIL")).isEqualTo(1);
		assertThat(read(weeks, "$.series.signUpsByMethod[0].GOOGLE")).isEqualTo(1);
		assertThat(read(weeks, "$.series.signUpsByMethod[1].APPLE")).isEqualTo(1);
		assertThat(values(weeks, "newBusinesses")).containsExactly(0, 1);
		assertThat(values(weeks, "membersJoined")).containsExactly(0, 1);
		assertThat(values(weeks, "usersDisabled")).containsExactly(0, 1);
		assertThat(values(weeks, "cumulativeUsers")).containsExactly(12, 15);

		String months = body(viewer, "growth", "from=2020-03-01&to=2020-04-30&groupBy=month");
		assertThat((List<String>) read(months, "$.series.signUps[*].period")).containsExactly("2020-03", "2020-04");
		assertThat(values(months, "signUps")).containsExactly(3, 1);
		assertThat(values(months, "usersDeleted")).containsExactly(0, 1);
		assertThat(values(months, "cumulativeUsers")).containsExactly(15, 25);

		String platform = body(viewer, "growth", "from=2020-03-01&to=2020-03-31&platform=ANDROID&edition=BUSINESS");
		assertThat((List<String>) read(platform, "$.ignoredFilters.platform")).contains("signUps");
		assertThat((List<String>) read(platform, "$.ignoredFilters.edition")).contains("membersJoined");
		assertThat(values(platform, "signUps").stream().mapToInt(v -> (Integer) v).sum()).isEqualTo(1);
	}

	@Test
	void engagementDevicesAndLinkedAccounts() {
		Signed viewer = signedIn(StaffRole.VIEWER);
		String days = body(viewer, "engagement", "from=2020-03-02&to=2020-03-09");
		assertThat(read(days, "$.series.activeUsers[2].period")).isEqualTo("2020-03-04");
		assertThat(read(days, "$.series.activeUsers[2].dau")).isEqualTo(1);
		assertThat(read(days, "$.series.activeUsers[2].wau")).isEqualTo(2);
		assertThat(read(days, "$.series.activeUsers[7].dau")).isEqualTo(2);
		assertThat(read(days, "$.series.activeUsers[7].mau")).isEqualTo(3);
		String weeks = body(viewer, "engagement", "from=2020-03-02&to=2020-03-15&groupBy=week&platform=IOS");
		assertThat(values(weeks, "activeDevices")).containsExactly(3, 4);
		String inactive = body(viewer, "engagement", "from=2020-04-01&to=2020-04-30");
		assertThat(read(inactive, "$.metrics.inactiveAsOf")).isEqualTo("2020-04-15");
		assertThat(read(inactive, "$.metrics.inactiveUsers30d")).isEqualTo(2);

		String devices = body(viewer, "devices", "from=2020-03-02&to=2020-03-15&groupBy=week&edition=BUSINESS");
		assertThat(values(devices, "deviceLimitHits")).containsExactly(0, 1);
		assertThat(values(devices, "devicesRemoved")).containsExactly(1, 0);
		assertThat(read(devices, "$.series.platformMix[1].ANDROID")).isEqualTo(3);
		assertThat((List<String>) read(devices, "$.ignoredFilters.edition")).containsExactly("devicesRemoved");

		String accounts = body(viewer, "linked-accounts", "from=2020-03-01&to=2020-03-09");
		assertThat(read(accounts, "$.metrics.averagePerPersonalUser")).isEqualTo(1.0);
		assertThat(read(accounts, "$.metrics.averagePerWorkspace")).isEqualTo(1.5);
		assertThat(read(accounts, "$.metrics.usersAtLimit")).isEqualTo(2);
		assertThat(read(accounts, "$.series.linkedAccounts[1].total")).isEqualTo(18);
		assertThat(values(accounts, "planLimitHits").stream().mapToInt(v -> (Integer) v).sum()).isEqualTo(1);
	}

	@Test
	void businessesRevenueFunnelAndRetention() {
		Signed support = signedIn(StaffRole.SUPPORT);
		String businesses = body(support, "businesses", "from=2020-03-01&to=2020-03-09");
		assertThat(read(businesses, "$.series.seats[1].bought")).isEqualTo(10);
		assertThat(read(businesses, "$.series.byStatus[1].SUSPENDED")).isEqualTo(1);
		assertThat(read(businesses, "$.series.workspacesPerBusiness[1].value")).isEqualTo(2.0);
		assertThat(read(businesses, "$.metrics.overdueInvoices")).isNull();

		String revenue = body(support, "revenue", "edition=PERSONAL");
		assertThat((Map<String, Object>) read(revenue, "$.metrics")).containsKeys("mrr", "arpu", "refunds").allSatisfy((k, v) -> assertThat(v).isNull());
		assertThat((List<String>) read(revenue, "$.ignoredFilters.edition")).contains("mrr");

		String funnel = body(support, "funnel", "from=2020-03-01&to=2020-03-31");
		assertThat((List<Integer>) read(funnel, "$.series.funnel[*].count")).containsExactly(3, 2, 1, 2, 2);
		assertThat((List<Double>) read(funnel, "$.series.funnel[*].percent")).containsExactly(100.0, 66.7, 33.3, 66.7, 66.7);

		String retention = body(support, "retention", "from=2020-03-01&to=2020-03-31");
		assertThat(read(retention, "$.series.retention[0].period")).isEqualTo("2020-03-02");
		assertThat(read(retention, "$.series.retention[0].users")).isEqualTo(2);
		assertThat(read(retention, "$.series.retention[0].day1")).isEqualTo(1.0);
		assertThat(read(retention, "$.series.retention[0].day7")).isEqualTo(0.5);
		assertThat(read(retention, "$.series.retention[0].day30")).isEqualTo(0.5);
		assertThat(read(retention, "$.series.retention[0].day90")).isEqualTo(0.0);
		assertThat(read(retention, "$.series.retention[0].paid")).isNull();
		assertThat(read(retention, "$.series.retention[1].day1")).isEqualTo(0.0);
	}

	@Test
	void rangeTabAndRoles() {
		Signed finance = signedIn(StaffRole.FINANCE);
		tab(finance, "overview", "from=2019-02-01&to=2020-03-06").expectStatus().isOk();
		tab(finance, "overview", "from=2019-01-31&to=2020-03-06").expectStatus().isBadRequest();
		tab(finance, "overview", "from=2020-03-06&to=2020-03-01").expectStatus().isBadRequest();
		tab(finance, "overview", "groupBy=year").expectStatus().isBadRequest();
		tab(finance, "nope", "").expectStatus().isBadRequest();
		String defaults = body(finance, "growth", "");
		assertThat((List<Object>) read(defaults, "$.series.signUps")).hasSize(30);
		assertThat(read(defaults, "$.groupBy")).isEqualTo("day");
	}

	@Test
	void csvExportIsOwnerOnlyAndAudited() {
		get("/admin/v1/analytics/export?tab=growth", signedIn(StaffRole.SUPPORT)).expectStatus().isForbidden();
		Signed owner = signedIn(StaffRole.OWNER);
		String csv = get("/admin/v1/analytics/export?tab=growth&from=2020-03-01&to=2020-04-30&groupBy=month", owner).expectStatus()
			.isOk()
			.expectHeader().contentTypeCompatibleWith(MediaType.parseMediaType("text/csv"))
			.expectBody(String.class).returnResult().getResponseBody();
		assertThat(csv).startsWith("section,period,key,value\n").contains("signUps,2020-03,value,3\n").contains("signUpsByMethod,2020-03,GOOGLE,1\n");
		assertThat(this.mongo.exists(Query.query(Criteria.where("action").is("analytics.export").and("targetId").is("growth")),
				AuditEvent.class).block()).isTrue();
	}

}
