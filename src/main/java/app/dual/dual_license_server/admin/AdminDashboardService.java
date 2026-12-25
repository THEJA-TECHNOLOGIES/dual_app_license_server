package app.dual.dual_license_server.admin;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import org.bson.Document;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.admin.dto.response.AdminDashboardResponse;
import app.dual.dual_license_server.user.ProductEvent;
import app.dual.dual_license_server.user.User;
import app.dual.dual_license_server.user.UserActivityDay;

/** {@code GET /admin/v1/dashboard}: live counts (reused for {@code app.analytics.cache-ttl}), IST days. */
@Service
public class AdminDashboardService {

	static final int FAILING_DOMAINS = 5;

	private final StaffAccess access;

	private final DailyStatsService stats;

	private final SiteHealthService siteHealth;

	private final RevenueService revenue;

	private final ReactiveMongoTemplate mongo;

	private final Clock clock;

	private final LiveCache<AdminDashboardResponse> cache;

	AdminDashboardService(StaffAccess access, DailyStatsService stats, SiteHealthService siteHealth, RevenueService revenue,
			ReactiveMongoTemplate mongo, Clock clock, AnalyticsProperties properties) {
		this.access = access;
		this.stats = stats;
		this.siteHealth = siteHealth;
		this.revenue = revenue;
		this.mongo = mongo;
		this.clock = clock;
		this.cache = new LiveCache<>(properties.cacheTtl());
	}

	/** Every role; {@code money} only for OWNER and FINANCE. */
	public Mono<AdminDashboardResponse> dashboard(StaffPrincipal principal) {
		return this.access.caller(principal, StaffRole.values())
			.flatMap(caller -> this.cache.get("dashboard", this::compute)
				.map(found -> AdminBillingService.money(caller) ? found
						: new AdminDashboardResponse(found.generatedAt(), found.personal(), found.business(), found.latestProblems(),
								null)));
	}

	private Mono<AdminDashboardResponse> compute() {
		Instant now = this.clock.instant();
		LocalDate today = LocalDate.ofInstant(now, UserActivityDay.ACTIVITY_ZONE);
		Instant todayStart = today.atStartOfDay(UserActivityDay.ACTIVITY_ZONE).toInstant();
		Instant weekStart = today.minusDays(6).atStartOfDay(UserActivityDay.ACTIVITY_ZONE).toInstant();
		return this.stats.userCounts()
			.zipWhen(_ -> this.stats.deviceCounts())
			.zipWhen(_ -> this.stats.businesses(now))
			.zipWhen(_ -> counts(Criteria.where("edition").ne(User.Edition.BUSINESS), today, todayStart, weekStart))
			.zipWhen(_ -> counts(Criteria.where("edition").is(User.Edition.BUSINESS), today, todayStart, weekStart))
			.zipWhen(_ -> problems(now, today).zipWhen(_ -> money()))
			.map(found -> {
				List<Document> users = found.getT1().getT1().getT1().getT1().getT1();
				List<Document> devices = found.getT1().getT1().getT1().getT1().getT2();
				DailyStats.Businesses businesses = found.getT1().getT1().getT1().getT2();
				long[] p = found.getT1().getT1().getT2();
				long[] b = found.getT1().getT2();
				DailyStats.Edition personal = this.stats.edition(DailyStatsService.PERSONAL, users, devices, Map.of());
				DailyStats.Edition business = this.stats.edition(DailyStatsService.BUSINESS, users, devices, Map.of());
				return new AdminDashboardResponse(now,
						new AdminDashboardResponse.Edition(notDeleted(personal), p[0], p[1], p[2], personal.devices(),
								personal.payingUsersByPlan()),
						new AdminDashboardResponse.BusinessEdition(notDeleted(business), b[0], b[1], b[2], business.devices(),
								business.payingUsersByPlan(), businesses.byStatus(), businesses.seatsBought(), businesses.seatsUsed()),
						found.getT2().getT1(), found.getT2().getT2());
			});
	}

	/** Failed renewals of the last 30 IST days; {@code churnedMrr} and {@code latestPayments} are not filled. */
	private Mono<AdminDashboardResponse.Money> money() {
		return this.revenue.mrr(null, null)
			.zipWhen(_ -> this.revenue.failedRenewals(30))
			.zipWhen(_ -> this.revenue.overdue())
			.map(found -> new AdminDashboardResponse.Money(found.getT1().getT1(), null, found.getT1().getT2(), found.getT2(), null));
	}

	private static long notDeleted(DailyStats.Edition edition) {
		return edition.users() - edition.usersByStatus().getOrDefault(User.Status.DELETED.name(), 0L);
	}

	/** New today, new in the last 7 days, active today, for users of the edition. */
	private Mono<long[]> counts(Criteria edition, LocalDate today, Instant todayStart, Instant weekStart) {
		Mono<Long> newToday = this.mongo.count(Query.query(Criteria.where("createdAt").gte(todayStart).andOperator(edition)), User.class);
		Mono<Long> newWeek = this.mongo.count(Query.query(Criteria.where("createdAt").gte(weekStart).andOperator(edition)), User.class);
		// One row per user and day, so rows are users.
		Mono<Long> dau = this.mongo.count(Query.query(Criteria.where("day").is(today.toString()).andOperator(edition)),
				UserActivityDay.class);
		return newToday.zipWhen(_ -> newWeek)
			.zipWhen(_ -> dau)
			.map(found -> new long[] { found.getT1().getT1(), found.getT1().getT2(), found.getT2() });
	}

	private Mono<AdminDashboardResponse.LatestProblems> problems(Instant now, LocalDate today) {
		Criteria lastDay = Criteria.where("receivedAt").gte(now.minus(Duration.ofHours(24))).and("domain").ne(null);
		Mono<List<AdminDashboardResponse.FailingDomain>> domains = this.siteHealth.summaries(lastDay, FAILING_DOMAINS)
			.map(found -> found.stream().map(d -> new AdminDashboardResponse.FailingDomain(d.domain(), d.count(), d.users())).toList());
		return domains.zipWhen(_ -> hits(ProductEvent.Type.DEVICE_LIMIT_HIT, today))
			.zipWhen(_ -> hits(ProductEvent.Type.PLAN_LIMIT_HIT, today))
			.map(found -> new AdminDashboardResponse.LatestProblems(found.getT1().getT1(), found.getT1().getT2(), found.getT2()));
	}

	private Mono<Long> hits(ProductEvent.Type type, LocalDate today) {
		return this.mongo.count(Query.query(Criteria.where("type").is(type).and("day").is(today.toString())), ProductEvent.class);
	}

}
