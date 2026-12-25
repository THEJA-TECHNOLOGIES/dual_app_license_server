package app.dual.dual_license_server.admin;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;

import org.bson.Document;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.aggregation.DateOperators;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.admin.dto.response.AnalyticsResponse;
import app.dual.dual_license_server.billing.PlanCatalog;
import app.dual.dual_license_server.billing.Subscription;
import app.dual.dual_license_server.business.Business;
import app.dual.dual_license_server.device.Device;
import app.dual.dual_license_server.user.ProductEvent;
import app.dual.dual_license_server.user.User;
import app.dual.dual_license_server.user.UserActivityDay;

/**
 * {@code GET /admin/v1/analytics/{tab}}: live numbers aggregated from stored rows (reused for
 * {@code app.analytics.cache-ttl}) and day totals from {@code daily_stats}. Days are IST; the
 * range is {@code from} to {@code to} inclusive, at most 400 days, default the last 30. Filters
 * that a figure can't use are listed in {@code ignoredFilters}. Billing figures are
 * for OWNER and FINANCE; other roles get null.
 */
@Service
public class AdminAnalyticsService {

	static final int MAX_DAYS = 400;

	static final int DEFAULT_DAYS = 30;

	static final List<String> TABS = List.of("overview", "growth", "engagement", "devices", "linked-accounts", "businesses",
			"revenue", "funnel", "retention");

	static final String ZONE = UserActivityDay.ACTIVITY_ZONE.getId();

	private final StaffAccess access;

	private final StaffAuditService audit;

	private final ReactiveMongoTemplate mongo;

	private final Clock clock;

	private final LiveCache<AnalyticsResponse> cache;

	private final PlanCatalog plans;

	private final RevenueService revenue;

	AdminAnalyticsService(StaffAccess access, StaffAuditService audit, ReactiveMongoTemplate mongo, Clock clock,
			AnalyticsProperties properties, PlanCatalog plans, RevenueService revenue) {
		this.revenue = revenue;
		this.plans = plans;
		this.access = access;
		this.audit = audit;
		this.mongo = mongo;
		this.clock = clock;
		this.cache = new LiveCache<>(properties.cacheTtl());
	}

	enum GroupBy {

		DAY, WEEK, MONTH;

		String period(LocalDate day) {
			return switch (this) {
				case DAY -> day.toString();
				case WEEK -> day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).toString();
				case MONTH -> YearMonth.from(day).toString();
			};
		}

	}

	/** One request: range, grouping and filters, and the figures that ignored a filter. */
	record Q(String tab, LocalDate from, LocalDate to, GroupBy groupBy, User.Edition edition, String plan, Device.Platform platform,
			Map<String, List<String>> ignored) {

		/** Periods in the range, in order. */
		List<String> periods() {
			Set<String> periods = new LinkedHashSet<>();
			for (LocalDate d = this.from; !d.isAfter(this.to); d = d.plusDays(1)) {
				periods.add(this.groupBy.period(d));
			}
			return new ArrayList<>(periods);
		}

		/** The last day of {@code period} within the range. */
		LocalDate periodEnd(String period) {
			LocalDate end = switch (this.groupBy) {
				case DAY -> LocalDate.parse(period);
				case WEEK -> LocalDate.parse(period).plusDays(6);
				case MONTH -> YearMonth.parse(period).atEndOfMonth();
			};
			return end.isAfter(this.to) ? this.to : end;
		}

		Instant start() {
			return this.from.atStartOfDay(UserActivityDay.ACTIVITY_ZONE).toInstant();
		}

		Instant end() {
			return this.to.plusDays(1).atStartOfDay(UserActivityDay.ACTIVITY_ZONE).toInstant();
		}

		/** Notes that {@code figures} don't use {@code filter}, if it was given. */
		void ignore(String filter, String... figures) {
			boolean given = switch (filter) {
				case "edition" -> this.edition != null;
				case "plan" -> this.plan != null;
				case "platform" -> this.platform != null;
				default -> false;
			};
			if (given) {
				this.ignored.computeIfAbsent(filter, _ -> new ArrayList<>()).addAll(List.of(figures));
			}
		}

		/** The edition filter on {@code field} (rows without an edition are Personal); empty without the filter. */
		Criteria edition(String field) {
			if (this.edition == null) {
				return new Criteria();
			}
			return (this.edition == User.Edition.BUSINESS) ? Criteria.where(field).is(User.Edition.BUSINESS.name())
					: Criteria.where(field).ne(User.Edition.BUSINESS.name());
		}

		Criteria plan(String field) {
			return (this.plan == null) ? new Criteria() : Criteria.where(field).is(this.plan);
		}

		Criteria platform(String field) {
			return (this.platform == null) ? new Criteria() : Criteria.where(field).is(this.platform.name());
		}

		Map<String, String> filters() {
			Map<String, String> filters = new LinkedHashMap<>();
			if (this.edition != null) {
				filters.put("edition", this.edition.name());
			}
			if (this.plan != null) {
				filters.put("plan", this.plan);
			}
			if (this.platform != null) {
				filters.put("platform", this.platform.name());
			}
			return filters;
		}

	}

	/** The parsed and checked request (400 for a bad tab, grouping or range). */
	Q query(String tab, LocalDate from, LocalDate to, String groupBy, User.Edition edition, String plan, Device.Platform platform) {
		if (!TABS.contains(tab)) {
			throw StaffAccess.badField("tab", "must be one of " + String.join(", ", TABS));
		}
		GroupBy grouping;
		try {
			grouping = StringUtils.hasText(groupBy) ? GroupBy.valueOf(groupBy.trim().toUpperCase(Locale.ROOT)) : GroupBy.DAY;
		}
		catch (IllegalArgumentException ex) {
			throw StaffAccess.badField("groupBy", "must be day, week or month");
		}
		LocalDate end = (to != null) ? to : LocalDate.ofInstant(this.clock.instant(), UserActivityDay.ACTIVITY_ZONE);
		LocalDate start = (from != null) ? from : end.minusDays(DEFAULT_DAYS - 1);
		if (start.isAfter(end)) {
			throw StaffAccess.badField("from", "must not be after to");
		}
		if (ChronoUnit.DAYS.between(start, end) + 1 > MAX_DAYS) {
			throw StaffAccess.badField("from", "the range is at most " + MAX_DAYS + " days");
		}
		return new Q(tab, start, end, grouping, edition, StringUtils.hasText(plan) ? plan.trim() : null, platform,
				new LinkedHashMap<>());
	}

	/** Every role; money figures are null for SUPPORT and VIEWER. */
	public Mono<AnalyticsResponse> tab(StaffPrincipal principal, String tab, LocalDate from, LocalDate to, String groupBy,
			User.Edition edition, String plan, Device.Platform platform) {
		return Mono.fromCallable(() -> query(tab, from, to, groupBy, edition, plan, platform))
			.flatMap(q -> this.access.caller(principal, StaffRole.values()).flatMap(caller -> answer(q, AdminBillingService.money(caller))));
	}

	/** {@code GET /admin/v1/analytics/export} (OWNER): the tab as CSV ({@code section,period,key,value}); audited. */
	public Mono<String> export(StaffPrincipal principal, String tab, LocalDate from, LocalDate to, String groupBy,
			User.Edition edition, String plan, Device.Platform platform) {
		return Mono.fromCallable(() -> query(tab, from, to, groupBy, edition, plan, platform))
			.flatMap(q -> this.access.caller(principal, StaffRole.OWNER).flatMap(caller -> answer(q, true).flatMap(found -> {
				Map<String, Object> details = new LinkedHashMap<>();
				details.put("from", found.from().toString());
				details.put("to", found.to().toString());
				details.put("groupBy", found.groupBy());
				details.putAll(found.filters());
				return this.audit.record(caller, StaffAuditService.Entry.builder()
					.action("analytics.export")
					.targetType("analytics")
					.targetId(found.tab())
					.targetLabel(found.tab())
					.details(details)
					.build()).thenReturn(csv(found));
			})));
	}

	static String csv(AnalyticsResponse found) {
		StringBuilder out = new StringBuilder("section,period,key,value\n");
		found.metrics().forEach((name, value) -> row(out, "metrics", "", name, value));
		found.series().forEach((name, rows) -> rows.forEach(r -> {
			Object period = r.containsKey("period") ? r.get("period") : r.get("step");
			r.forEach((key, value) -> {
				if (!key.equals("period") && !key.equals("step")) {
					row(out, name, period, key, value);
				}
			});
		}));
		return out.toString();
	}

	private static void row(StringBuilder out, String section, Object period, String key, Object value) {
		out.append(cell(section)).append(',').append(cell(period)).append(',').append(cell(key)).append(',').append(cell(value))
			.append('\n');
	}

	private static String cell(Object value) {
		if (value == null) {
			return "";
		}
		String text = value.toString();
		return text.matches("[A-Za-z0-9 ._:+-]*") ? text : "\"" + text.replace("\"", "\"\"") + "\"";
	}

	private Mono<AnalyticsResponse> answer(Q q, boolean money) {
		String key = String.join("|", q.tab(), q.from().toString(), q.to().toString(), q.groupBy().name(), String.valueOf(q.edition()),
				String.valueOf(q.plan()), String.valueOf(q.platform()), String.valueOf(money));
		return this.cache.get(key, () -> {
			Map<String, Object> metrics = new LinkedHashMap<>();
			Map<String, List<Map<String, Object>>> series = new LinkedHashMap<>();
			Mono<Void> work = switch (q.tab()) {
				case "overview" -> overview(q, money, metrics);
				case "growth" -> growth(q, series);
				case "engagement" -> engagement(q, metrics, series);
				case "devices" -> devices(q, series);
				case "linked-accounts" -> linkedAccounts(q, metrics, series);
				case "businesses" -> businesses(q, money, metrics, series);
				case "revenue" -> revenue(q, money, metrics, series);
				case "funnel" -> funnel(q, metrics, series);
				default -> retention(q, series);
			};
			return work.then(Mono.fromCallable(() -> new AnalyticsResponse(q.tab(), q.from(), q.to(), q.groupBy().name().toLowerCase(Locale.ROOT),
					q.filters(), q.ignored(), metrics, series)));
		});
	}

	// --- tabs

	private Mono<Void> overview(Q q, boolean money, Map<String, Object> metrics) {
		q.ignore("platform", "totalUsers", "newUsers", "payingUsers", "conversionToPaid");
		q.ignore("plan", "dau", "wau", "mau", "stickiness");
		Criteria newUsers = Criteria.where("createdAt").gte(q.start()).lt(q.end()).andOperator(q.edition("edition"), q.plan("planCode"));
		return latestSnapshot(q).map(Optional::of)
			.defaultIfEmpty(Optional.empty())
			.zipWhen(_ -> this.mongo.count(Query.query(newUsers), "users"))
			.zipWhen(_ -> activeUsers(q, q.to().minusDays(29), q.to()))
			.doOnNext(found -> {
				DailyStats latest = found.getT1().getT1().orElse(null);
				Map<String, Set<String>> days = found.getT2();
				long total = (latest == null) ? 0 : totalUsers(q, latest);
				long paying = (latest == null) ? 0 : payingUsers(q, latest);
				long dau = distinct(days, q.to(), q.to());
				long mau = distinct(days, q.to().minusDays(29), q.to());
				metrics.put("totalUsers", (latest == null) ? null : total);
				metrics.put("snapshotDay", (latest == null) ? null : latest.day());
				metrics.put("newUsers", found.getT1().getT2());
				metrics.put("dau", dau);
				metrics.put("wau", distinct(days, q.to().minusDays(6), q.to()));
				metrics.put("mau", mau);
				metrics.put("stickiness", ratio(dau, mau));
				metrics.put("payingUsers", (latest == null) ? null : paying);
				metrics.put("conversionToPaid", (latest == null) ? null : ratio(paying, total));
				metrics.put("mrr", null);
			})
			.then(money ? this.revenue.mrr(ownerType(q), q.plan()).doOnNext(mrr -> {
				q.ignore("platform", "mrr");
				metrics.put("mrr", mrr);
			}).then() : Mono.empty());
	}

	private Mono<Void> growth(Q q, Map<String, List<Map<String, Object>>> series) {
		q.ignore("platform", "signUps", "cumulativeUsers", "signUpsByMethod", "newBusinesses", "membersJoined", "usersDisabled",
				"usersDeleted");
		q.ignore("edition", "newBusinesses", "membersJoined", "usersDisabled");
		q.ignore("plan", "membersJoined", "usersDisabled");
		Criteria users = Criteria.where("createdAt").gte(q.start()).lt(q.end()).andOperator(q.edition("edition"), q.plan("planCode"));
		return perDay("users", users, "createdAt").doOnNext(days -> series.put("signUps", sums(q, days)))
			.then(snapshots(q).doOnNext(found -> series.put("cumulativeUsers", snapshotSeries(q, found,
					s -> Map.of("value", totalUsers(q, s))))))
			.then(signUpsByMethod(q, users).doOnNext(rows -> series.put("signUpsByMethod", rows)))
			.then(perDay("businesses", Criteria.where("createdAt").gte(q.start()).lt(q.end()).and("status").ne(Business.Status.DELETED.name())
					.andOperator(q.plan("planCode")), "createdAt")
				.doOnNext(days -> series.put("newBusinesses", sums(q, days))))
			.then(perDay("business_members", Criteria.where("joinedAt").gte(q.start()).lt(q.end()), "joinedAt")
				.doOnNext(days -> series.put("membersJoined", sums(q, days))))
			.then(perDay("audit_events", Criteria.where("createdAt").gte(q.start()).lt(q.end())
				.and("action").in("user.disable", "member.remove"), "createdAt")
				.doOnNext(days -> series.put("usersDisabled", sums(q, days))))
			.then(perDay("users", Criteria.where("deletedAt").gte(q.start()).lt(q.end()).andOperator(q.edition("edition"), q.plan("planCode")),
					"deletedAt")
				.doOnNext(days -> series.put("usersDeleted", sums(q, days))))
			.then();
	}

	private Mono<Void> engagement(Q q, Map<String, Object> metrics, Map<String, List<Map<String, Object>>> series) {
		q.ignore("plan", "activeUsers", "activeDevices");
		q.ignore("platform", "inactiveUsers30d");
		return activeUsers(q, q.from().minusDays(29), q.to()).doOnNext(days -> {
			List<Map<String, Object>> rows = new ArrayList<>();
			for (String period : q.periods()) {
				LocalDate end = q.periodEnd(period);
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("period", period);
				row.put("dau", distinct(days, end, end));
				row.put("wau", distinct(days, end.minusDays(6), end));
				row.put("mau", distinct(days, end.minusDays(29), end));
				rows.add(row);
			}
			series.put("activeUsers", rows);
		})
			.then(snapshots(q).doOnNext(found -> series.put("activeDevices", snapshotSeries(q, found, s -> Map.of("value", devices(q, s))))))
			.then(latestSnapshot(q).map(DailyStats::day).defaultIfEmpty(q.to().toString()).flatMap(day -> inactiveUsers(q, LocalDate.parse(day))
				.doOnNext(count -> {
					metrics.put("inactiveUsers30d", count);
					metrics.put("inactiveAsOf", day);
				})))
			.then();
	}

	private Mono<Void> devices(Q q, Map<String, List<Map<String, Object>>> series) {
		q.ignore("plan", "platformMix", "appVersions", "deviceLimitHits", "devicesRemoved");
		q.ignore("platform", "appVersions");
		q.ignore("edition", "devicesRemoved");
		Criteria hits = Criteria.where("type").is(ProductEvent.Type.DEVICE_LIMIT_HIT.name())
			.and("day").gte(q.from().toString()).lte(q.to().toString())
			.andOperator(q.edition("edition"), q.platform("platform"));
		Criteria removed = Criteria.where("revokedAt").gte(q.start()).lt(q.end()).and("platform").ne(Device.Platform.WEB.name())
			.andOperator(q.platform("platform"));
		return snapshots(q).doOnNext(found -> {
			series.put("platformMix", snapshotSeries(q, found, s -> {
				Map<String, Object> mix = new TreeMap<>();
				editions(q, s).forEach(e -> e.devicesByPlatform().forEach((platform, count) -> {
					if (q.platform() == null || q.platform().name().equals(platform)) {
						mix.merge(platform, count, (a, b) -> (Long) a + (Long) b);
					}
				}));
				return mix;
			}));
			series.put("appVersions", snapshotSeries(q, found, s -> {
				Map<String, Object> versions = new TreeMap<>();
				editions(q, s).forEach(e -> e.devicesByAppVersion().forEach(c -> versions.merge(c.key(), c.count(), (a, b) -> (Long) a + (Long) b)));
				return versions;
			}));
		})
			.then(eventDays(hits).doOnNext(days -> series.put("deviceLimitHits", sums(q, days))))
			.then(perDay("devices", removed, "revokedAt").doOnNext(days -> series.put("devicesRemoved", sums(q, days))))
			.then();
	}

	private Mono<Void> linkedAccounts(Q q, Map<String, Object> metrics, Map<String, List<Map<String, Object>>> series) {
		q.ignore("plan", "linkedAccounts", "averagePerPersonalUser", "averagePerWorkspace", "atLimit", "planLimitHits");
		q.ignore("platform", "linkedAccounts", "averagePerPersonalUser", "averagePerWorkspace", "atLimit");
		q.ignore("edition", "averagePerPersonalUser", "averagePerWorkspace", "atLimit");
		Criteria hits = Criteria.where("type").is(ProductEvent.Type.PLAN_LIMIT_HIT.name())
			.and("day").gte(q.from().toString()).lte(q.to().toString())
			.andOperator(q.edition("edition"), q.platform("platform"));
		return snapshots(q).doOnNext(found -> {
			series.put("linkedAccounts", snapshotSeries(q, found, s -> {
				Map<String, Object> row = new TreeMap<>();
				long total = 0;
				for (DailyStats.Edition e : editions(q, s)) {
					total += e.linkedAccounts();
					e.linkedAccountsByType().forEach((type, count) -> row.merge(type, count, (a, b) -> (Long) a + (Long) b));
				}
				row.put("total", total);
				return row;
			}));
			series.put("atLimit", snapshotSeries(q, found,
					s -> Map.of("users", s.personalUsersAtLimit(), "workspaces", s.businesses().workspacesAtLimit())));
		})
			.then(latestSnapshot(q).doOnNext(latest -> {
				long personalUsers = latest.personal().users()
						- latest.personal().usersByStatus().getOrDefault(User.Status.DELETED.name(), 0L);
				metrics.put("averagePerPersonalUser", ratio(latest.personal().linkedAccounts(), personalUsers));
				metrics.put("averagePerWorkspace", ratio(latest.business().linkedAccounts(), latest.businesses().workspaces()));
				metrics.put("usersAtLimit", latest.personalUsersAtLimit());
				metrics.put("workspacesAtLimit", latest.businesses().workspacesAtLimit());
				metrics.put("snapshotDay", latest.day());
			}))
			.then(eventDays(hits).doOnNext(days -> series.put("planLimitHits", sums(q, days))))
			.then();
	}

	private Mono<Void> businesses(Q q, boolean money, Map<String, Object> metrics, Map<String, List<Map<String, Object>>> series) {
		q.ignore("edition", "byStatus", "seats", "workspacesPerBusiness");
		q.ignore("plan", "byStatus", "seats", "workspacesPerBusiness");
		q.ignore("platform", "byStatus", "seats", "workspacesPerBusiness");
		metrics.put("overdueInvoices", null);
		metrics.put("businessMrr", null);
		return snapshots(q).doOnNext(found -> {
			series.put("byStatus", snapshotSeries(q, found, s -> new TreeMap<>(s.businesses().byStatus())));
			series.put("seats", snapshotSeries(q, found,
					s -> Map.of("bought", s.businesses().seatsBought(), "used", s.businesses().seatsUsed())));
			series.put("workspacesPerBusiness", snapshotSeries(q, found, s -> {
				long businesses = s.businesses().byStatus().values().stream().mapToLong(Long::longValue).sum();
				Map<String, Object> row = new HashMap<>();
				row.put("value", ratio(s.businesses().workspaces(), businesses));
				return row;
			}));
		})
			.then(money ? this.revenue.mrr(Subscription.OwnerType.BUSINESS, q.plan())
				.zipWhen(_ -> this.revenue.overdue())
				.doOnNext(found -> {
					q.ignore("edition", "overdueInvoices", "businessMrr");
					q.ignore("plan", "overdueInvoices");
					q.ignore("platform", "overdueInvoices", "businessMrr");
					metrics.put("businessMrr", found.getT1());
					metrics.put("overdueInvoices", found.getT2());
				}).then() : Mono.empty());
	}

	private Mono<Void> revenue(Q q, boolean money, Map<String, Object> metrics, Map<String, List<Map<String, Object>>> series) {
		List<String> all = List.of("mrr", "revenue", "arpu", "churnedMrr", "renewals", "failedRenewals", "refunds",
				"conversionByPaymentSource");
		all.forEach(name -> metrics.put(name, null));
		String[] figures = all.toArray(String[]::new);
		q.ignore("platform", figures);
		if (money) {
			q.ignore("edition", "failedRenewals", "conversionByPaymentSource");
			q.ignore("plan", "failedRenewals", "conversionByPaymentSource");
			return this.revenue.revenue(q, ownerType(q), metrics, series);
		}
		q.ignore("edition", figures);
		q.ignore("plan", figures);
		return Mono.empty();
	}

	/** Who pays in the edition asked for; null without the filter. */
	private static Subscription.OwnerType ownerType(Q q) {
		return (q.edition() == null) ? null
				: (q.edition() == User.Edition.BUSINESS) ? Subscription.OwnerType.BUSINESS : Subscription.OwnerType.USER;
	}

	/** Users who signed up in the range, through the steps; each step counted among them, percent of the first. */
	private Mono<Void> funnel(Q q, Map<String, Object> metrics, Map<String, List<Map<String, Object>>> series) {
		q.ignore("platform", "funnel");
		Criteria cohort = Criteria.where("createdAt").gte(q.start()).lt(q.end()).andOperator(q.edition("edition"), q.plan("planCode"));
		return this.mongo.find(Query.query(cohort), User.class).collectList().flatMap(users -> {
			List<String> ids = users.stream().map(User::id).toList();
			long paying = users.stream()
				.filter(u -> u.status() == User.Status.ACTIVE && this.plans.isPaid(u.planCode()))
				.count();
			Mono<Long> added = distinctUsers("linked_accounts",
					new Criteria().orOperator(Criteria.where("userId").in(ids), Criteria.where("addedBy").in(ids)), ids);
			Mono<Long> hit = distinctUsers("product_events",
					Criteria.where("type").is(ProductEvent.Type.PLAN_LIMIT_HIT.name()).and("userId").in(ids), ids);
			Mono<Long> upgrade = distinctUsers("product_events",
					Criteria.where("type").is(ProductEvent.Type.UPGRADE_VIEWED.name()).and("userId").in(ids), ids);
			return added.zipWhen(_ -> hit).zipWhen(_ -> upgrade).doOnNext(found -> {
				long signedUp = ids.size();
				List<Map<String, Object>> rows = new ArrayList<>();
				step(rows, "signedUp", signedUp, signedUp);
				step(rows, "addedLinkedAccount", found.getT1().getT1(), signedUp);
				step(rows, "hitLimit", found.getT1().getT2(), signedUp);
				step(rows, "openedUpgrade", found.getT2(), signedUp);
				step(rows, "payingNow", paying, signedUp);
				series.put("funnel", rows);
				metrics.put("signedUp", signedUp);
				metrics.put("payingNow", paying);
			});
		}).then();
	}

	/**
	 * Cohorts by sign-up week (the Monday, whatever {@code groupBy}): the share of each cohort with
	 * an activity row exactly 1, 7, 30 and 90 IST days after their sign-up day, among members for
	 * whom that day has come (null when none has).
	 */
	private Mono<Void> retention(Q q, Map<String, List<Map<String, Object>>> series) {
		q.ignore("platform", "retention");
		Criteria cohort = Criteria.where("createdAt").gte(q.start()).lt(q.end()).andOperator(q.edition("edition"), q.plan("planCode"));
		LocalDate today = LocalDate.ofInstant(this.clock.instant(), UserActivityDay.ACTIVITY_ZONE);
		return this.mongo.find(Query.query(cohort), User.class).collectList().flatMap(users -> {
			List<String> ids = users.stream().map(User::id).toList();
			Query rows = Query.query(Criteria.where("userId").in(ids).and("day").gt(q.from().toString())
				.lte(q.to().plusDays(90).toString()));
			return this.mongo.find(rows, UserActivityDay.class)
				.collectMultimap(UserActivityDay::userId, UserActivityDay::day)
				.doOnNext(active -> {
					Map<String, List<User>> members = new TreeMap<>();
					users.forEach(u -> members.computeIfAbsent(
							GroupBy.WEEK.period(LocalDate.ofInstant(u.createdAt(), UserActivityDay.ACTIVITY_ZONE)), _ -> new ArrayList<>())
						.add(u));
					List<Map<String, Object>> out = new ArrayList<>();
					members.forEach((week, cohortUsers) -> {
						Map<String, Object> row = new LinkedHashMap<>();
						row.put("period", week);
						row.put("users", cohortUsers.size());
						for (int n : new int[] { 1, 7, 30, 90 }) {
							long eligible = 0;
							long kept = 0;
							for (User u : cohortUsers) {
								LocalDate target = LocalDate.ofInstant(u.createdAt(), UserActivityDay.ACTIVITY_ZONE).plusDays(n);
								if (target.isAfter(today)) {
									continue;
								}
								eligible++;
								if (active.getOrDefault(u.id(), List.of()).contains(target.toString())) {
									kept++;
								}
							}
							row.put("day" + n, ratio(kept, eligible));
						}
						row.put("paid", null);
						out.add(row);
					});
					series.put("retention", out);
				});
		}).then();
	}

	// --- helpers

	private static void step(List<Map<String, Object>> rows, String step, long count, long first) {
		Map<String, Object> row = new LinkedHashMap<>();
		row.put("step", step);
		row.put("count", count);
		row.put("percent", (first == 0) ? null : Math.round(count * 1000.0 / first) / 10.0);
		rows.add(row);
	}

	/** {@code a / b} to 4 decimals; null when {@code b} is 0. */
	static Double ratio(long a, long b) {
		return (b == 0) ? null : Math.round(a * 10000.0 / b) / 10000.0;
	}

	/** Distinct values of {@code userId} among {@code ids} in rows matching {@code match} (linked accounts: also {@code addedBy}). */
	private Mono<Long> distinctUsers(String collection, Criteria match, List<String> ids) {
		if (ids.isEmpty()) {
			return Mono.just(0L);
		}
		Set<String> cohort = new HashSet<>(ids);
		return this.mongo.find(Query.query(match), Document.class, collection)
			.flatMapIterable(d -> {
				List<String> who = new ArrayList<>();
				if (cohort.contains(d.getString("userId"))) {
					who.add(d.getString("userId"));
				}
				if (cohort.contains(d.getString("addedBy"))) {
					who.add(d.getString("addedBy"));
				}
				return who;
			})
			.distinct()
			.count();
	}

	/** Rows matching {@code match} counted per IST day of {@code dateField}. */
	private Mono<Map<String, Long>> perDay(String collection, Criteria match, String dateField) {
		Aggregation aggregation = Aggregation.newAggregation(Aggregation.match(match),
				Aggregation.project()
					.and(DateOperators.DateToString.dateOf(dateField).toString("%Y-%m-%d").withTimezone(DateOperators.Timezone.valueOf(ZONE)))
					.as("day"),
				Aggregation.group("day").count().as("count"));
		return this.mongo.aggregate(aggregation, collection, Document.class)
			.collectMap(d -> d.getString("_id"), DailyStatsService::number);
	}

	/** Product events matching {@code match} counted per {@code day}. */
	private Mono<Map<String, Long>> eventDays(Criteria match) {
		Aggregation aggregation = Aggregation.newAggregation(Aggregation.match(match), Aggregation.group("day").count().as("count"));
		return this.mongo.aggregate(aggregation, "product_events", Document.class)
			.collectMap(d -> d.getString("_id"), DailyStatsService::number);
	}

	/** Per-day counts summed into {@code [{period, value}]}, every period present. */
	private static List<Map<String, Object>> sums(Q q, Map<String, Long> days) {
		Map<String, Long> totals = new LinkedHashMap<>();
		q.periods().forEach(p -> totals.put(p, 0L));
		days.forEach((day, count) -> {
			if (day != null) {
				totals.computeIfPresent(q.groupBy().period(LocalDate.parse(day)), (_, sum) -> sum + count);
			}
		});
		List<Map<String, Object>> rows = new ArrayList<>();
		totals.forEach((period, value) -> {
			Map<String, Object> row = new LinkedHashMap<>();
			row.put("period", period);
			row.put("value", value);
			rows.add(row);
		});
		return rows;
	}

	/** Sign-ups per period by the provider of each user's first identity. */
	private Mono<List<Map<String, Object>>> signUpsByMethod(Q q, Criteria users) {
		return this.mongo.find(Query.query(users), User.class).collectList().flatMap(found -> {
			Map<String, String> periodOf = new HashMap<>();
			found.forEach(u -> periodOf.put(u.id(), q.groupBy().period(LocalDate.ofInstant(u.createdAt(), UserActivityDay.ACTIVITY_ZONE))));
			Aggregation first = Aggregation.newAggregation(Aggregation.match(Criteria.where("userId").in(periodOf.keySet())),
					Aggregation.sort(Sort.Direction.ASC, "createdAt"), Aggregation.group("userId").first("provider").as("provider"));
			return this.mongo.aggregate(first, "identities", Document.class).collectList().map(rows -> {
				Map<String, Map<String, Object>> byPeriod = new LinkedHashMap<>();
				for (String period : q.periods()) {
					Map<String, Object> row = new LinkedHashMap<>();
					row.put("period", period);
					row.put("EMAIL", 0L);
					row.put("GOOGLE", 0L);
					row.put("APPLE", 0L);
					byPeriod.put(period, row);
				}
				for (Document row : rows) {
					Map<String, Object> target = byPeriod.get(periodOf.get(row.getString("_id")));
					if (target != null && row.getString("provider") != null) {
						target.merge(row.getString("provider"), 1L, (a, b) -> (Long) a + (Long) b);
					}
				}
				return new ArrayList<>(byPeriod.values());
			});
		});
	}

	/** Users active per IST day from {@code first} to {@code last}, with the edition and platform filters. */
	private Mono<Map<String, Set<String>>> activeUsers(Q q, LocalDate first, LocalDate last) {
		Criteria match = Criteria.where("day").gte(first.toString()).lte(last.toString())
			.andOperator(q.edition("edition"), q.platform("platform"));
		Aggregation aggregation = Aggregation.newAggregation(Aggregation.match(match),
				Aggregation.group("day").addToSet("userId").as("users"));
		return this.mongo.aggregate(aggregation, "user_activity_days", Document.class)
			.collectMap(d -> d.getString("_id"), d -> new HashSet<>(d.getList("users", String.class)));
	}

	private static long distinct(Map<String, Set<String>> days, LocalDate first, LocalDate last) {
		Set<String> users = new HashSet<>();
		for (LocalDate d = first; !d.isAfter(last); d = d.plusDays(1)) {
			users.addAll(days.getOrDefault(d.toString(), Set.of()));
		}
		return users.size();
	}

	/** ACTIVE users (edition, plan) who signed up before the 30 days ending {@code day} and weren't active in them. */
	private Mono<Long> inactiveUsers(Q q, LocalDate day) {
		Instant windowStart = day.minusDays(29).atStartOfDay(UserActivityDay.ACTIVITY_ZONE).toInstant();
		Criteria rows = Criteria.where("day").gte(day.minusDays(29).toString()).lte(day.toString()).andOperator(q.edition("edition"));
		return this.mongo.findDistinct(Query.query(rows), "userId", "user_activity_days", UserActivityDay.class, String.class)
			.collectList()
			.flatMap(active -> this.mongo.count(Query.query(Criteria.where("status").is(User.Status.ACTIVE.name())
				.and("createdAt").lt(windowStart)
				.and("_id").nin(active)
				.andOperator(q.edition("edition"), q.plan("planCode"))), "users"));
	}

	/** Snapshots in the range, oldest first. */
	private Mono<List<DailyStats>> snapshots(Q q) {
		return this.mongo.find(Query.query(Criteria.where("_id").gte(q.from().toString()).lte(q.to().toString()))
			.with(Sort.by(Sort.Direction.ASC, "_id")), DailyStats.class).collectList();
	}

	/** The latest snapshot on or before {@code to}. */
	private Mono<DailyStats> latestSnapshot(Q q) {
		return this.mongo.findOne(Query.query(Criteria.where("_id").lte(q.to().toString())).with(Sort.by(Sort.Direction.DESC, "_id")),
				DailyStats.class);
	}

	/** The last snapshot in each period that has one: {@code [{period, <values>}]}. */
	private static List<Map<String, Object>> snapshotSeries(Q q, List<DailyStats> snapshots,
			Function<DailyStats, Map<String, Object>> values) {
		Map<String, DailyStats> last = new LinkedHashMap<>();
		snapshots.forEach(s -> last.put(q.groupBy().period(LocalDate.parse(s.day())), s));
		List<Map<String, Object>> rows = new ArrayList<>();
		last.forEach((period, s) -> {
			Map<String, Object> row = new LinkedHashMap<>();
			row.put("period", period);
			row.putAll(values.apply(s));
			rows.add(row);
		});
		return rows;
	}

	private static List<DailyStats.Edition> editions(Q q, DailyStats s) {
		if (q.edition() == null) {
			return List.of(s.personal(), s.business());
		}
		return List.of((q.edition() == User.Edition.BUSINESS) ? s.business() : s.personal());
	}

	/** Users not deleted (or on the plan filter) in the edition(s). */
	private static long totalUsers(Q q, DailyStats s) {
		return editions(q, s).stream()
			.mapToLong(e -> (q.plan() != null) ? e.usersByPlan().getOrDefault(q.plan(), 0L)
					: e.users() - e.usersByStatus().getOrDefault(User.Status.DELETED.name(), 0L))
			.sum();
	}

	private static long payingUsers(Q q, DailyStats s) {
		return editions(q, s).stream()
			.mapToLong(e -> (q.plan() != null) ? e.payingUsersByPlan().getOrDefault(q.plan(), 0L)
					: e.payingUsersByPlan().values().stream().mapToLong(Long::longValue).sum())
			.sum();
	}

	private static long devices(Q q, DailyStats s) {
		return editions(q, s).stream()
			.mapToLong(e -> (q.platform() != null) ? e.devicesByPlatform().getOrDefault(q.platform().name(), 0L) : e.devices())
			.sum();
	}

}
