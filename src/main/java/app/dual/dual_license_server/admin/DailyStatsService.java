package app.dual.dual_license_server.admin;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.aggregation.ConditionalOperators;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.admin.dto.response.AnalyticsSnapshotResponse;
import app.dual.dual_license_server.admin.mapper.AdminMapper;
import app.dual.dual_license_server.billing.PlanCatalog;
import app.dual.dual_license_server.business.Business;
import app.dual.dual_license_server.business.BusinessService;
import app.dual.dual_license_server.business.Workspace;
import app.dual.dual_license_server.common.PlanProperties;
import app.dual.dual_license_server.user.User;
import app.dual.dual_license_server.user.UserActivityDay;

/**
 * Writes {@code daily_stats}: the nightly job writes yesterday (IST) once; a duplicate key means
 * another instance already did. A hand-written (partial) document is replaced by the nightly one.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DailyStatsService {

	/** Plans nobody pays for. */
	static final Set<String> FREE_PLANS = Set.of("free", "business-free");

	static final int TOP_APP_VERSIONS = 10;

	static final String PERSONAL = User.Edition.PERSONAL.name();

	static final String BUSINESS = User.Edition.BUSINESS.name();

	private final ReactiveMongoTemplate mongo;

	private final BusinessService business;

	private final PlanCatalog plans;

	private final StaffAccess access;

	private final StaffAuditService audit;

	private final AdminMapper mapper;

	private final Clock clock;

	/** Yesterday, IST. */
	LocalDate yesterday() {
		return LocalDate.ofInstant(this.clock.instant(), UserActivityDay.ACTIVITY_ZONE).minusDays(1);
	}

	/** Writes yesterday's snapshot unless it exists (startup and the nightly job); never errors. */
	public Mono<Void> fillYesterday() {
		LocalDate day = yesterday();
		return this.mongo.exists(Query.query(Criteria.where("_id").is(day.toString()).and("partial").is(false)), DailyStats.class)
			.flatMap(done -> done ? Mono.<Void>empty() : write(day))
			.onErrorResume(error -> {
				log.warn("Could not write daily stats for {}: {}", day, error.toString());
				return Mono.empty();
			});
	}

	/**
	 * Inserts the snapshot for {@code day}. If the day exists: a partial document is replaced, a
	 * complete one is kept (logged and skipped).
	 */
	Mono<Void> write(LocalDate day) {
		return compute(day, false).flatMap(stats -> this.mongo.insert(stats)
			.then()
			.onErrorResume(DuplicateKeyException.class,
					_ -> this.mongo.findAndReplace(Query.query(Criteria.where("_id").is(stats.day()).and("partial").is(true)), stats)
						.switchIfEmpty(Mono.fromRunnable(() -> log.info("Daily stats for {} already written; skipped", day)))
						.then()));
	}

	/** {@code POST /admin/v1/analytics/snapshot} (OWNER): today's snapshot now, partial, replacing today's; audited. */
	public Mono<AnalyticsSnapshotResponse> snapshotNow(StaffPrincipal principal, String reason) {
		LocalDate today = LocalDate.ofInstant(this.clock.instant(), UserActivityDay.ACTIVITY_ZONE);
		return this.access.caller(principal, StaffRole.OWNER)
			.flatMap(caller -> compute(today, true).flatMap(this.mongo::save)
				.flatMap(saved -> this.audit.record(caller, StaffAuditService.Entry.builder()
					.action("analytics.snapshot")
					.targetType("daily-stats")
					.targetId(saved.day())
					.targetLabel(saved.day())
					.reason(reason)
					.build()).thenReturn(this.mapper.toSnapshot(saved))));
	}

	/** The current totals, labelled {@code day}. */
	Mono<DailyStats> compute(LocalDate day, boolean partial) {
		Instant now = this.clock.instant();
		return userCounts()
			.zipWhen(_ -> deviceCounts())
			.zipWhen(_ -> linkedAccountCounts(Criteria.where("workspaceId").is(null)))
			.zipWhen(_ -> linkedAccountCounts(Criteria.where("workspaceId").ne(null)))
			.zipWhen(_ -> personalUsersAtLimit())
			.zipWhen(_ -> businesses(now))
			.map(found -> {
				List<Document> users = found.getT1().getT1().getT1().getT1().getT1();
				List<Document> devices = found.getT1().getT1().getT1().getT1().getT2();
				Map<String, Long> personalAccounts = found.getT1().getT1().getT1().getT2();
				Map<String, Long> businessAccounts = found.getT1().getT1().getT2();
				return new DailyStats(day.toString(), now, partial, edition(PERSONAL, users, devices, personalAccounts),
						edition(BUSINESS, users, devices, businessAccounts), found.getT1().getT2(), found.getT2());
			});
	}

	static DailyStats.Edition edition(String edition, List<Document> users, List<Document> devices,
			Map<String, Long> accounts) {
		Map<String, Long> byStatus = new TreeMap<>();
		Map<String, Long> byPlan = new TreeMap<>();
		Map<String, Long> paying = new TreeMap<>();
		long total = 0;
		for (Document row : users) {
			Document id = (Document) row.get("_id");
			if (!edition.equals(id.getString("edition"))) {
				continue;
			}
			long count = number(row);
			String status = String.valueOf(id.getString("status"));
			String plan = String.valueOf(id.getString("planCode"));
			total += count;
			byStatus.merge(status, count, Long::sum);
			byPlan.merge(plan, count, Long::sum);
			if (User.Status.ACTIVE.name().equals(status) && !FREE_PLANS.contains(plan)) {
				paying.merge(plan, count, Long::sum);
			}
		}
		Map<String, Long> byPlatform = new TreeMap<>();
		Map<String, Long> byVersion = new HashMap<>();
		long deviceTotal = 0;
		for (Document row : devices) {
			Document id = (Document) row.get("_id");
			if (!edition.equals(id.getString("edition"))) {
				continue;
			}
			long count = number(row);
			deviceTotal += count;
			byPlatform.merge(String.valueOf(id.getString("platform")), count, Long::sum);
			byVersion.merge(String.valueOf(id.getString("appVersion")), count, Long::sum);
		}
		return new DailyStats.Edition(total, byStatus, byPlan, paying, deviceTotal, byPlatform, topVersions(byVersion),
				accounts.values().stream().mapToLong(Long::longValue).sum(), accounts);
	}

	/** The 10 most used versions, then {@code other} for the rest. */
	private static List<DailyStats.Count> topVersions(Map<String, Long> byVersion) {
		List<Map.Entry<String, Long>> sorted = byVersion.entrySet()
			.stream()
			.sorted(Map.Entry.<String, Long>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
			.toList();
		List<DailyStats.Count> top = new ArrayList<>();
		long other = 0;
		for (int i = 0; i < sorted.size(); i++) {
			if (i < TOP_APP_VERSIONS) {
				top.add(new DailyStats.Count(sorted.get(i).getKey(), sorted.get(i).getValue()));
			}
			else {
				other += sorted.get(i).getValue();
			}
		}
		if (other > 0) {
			top.add(new DailyStats.Count("other", other));
		}
		return top;
	}

	/** Users per edition, status and plan. */
	Mono<List<Document>> userCounts() {
		Aggregation aggregation = Aggregation.newAggregation(
				Aggregation.project("status", "planCode").and(ConditionalOperators.ifNull("edition").then(PERSONAL)).as("edition"),
				Aggregation.group("edition", "status", "planCode").count().as("count"));
		return this.mongo.aggregate(aggregation, "users", Document.class).collectList();
	}

	/** Active app devices per owner's edition, platform and app version. */
	Mono<List<Document>> deviceCounts() {
		Aggregation aggregation = Aggregation.newAggregation(
				Aggregation.match(Criteria.where("revokedAt").is(null).and("platform").ne("WEB")),
				Aggregation.lookup("users", "userId", "_id", "user"), Aggregation.unwind("user", true),
				Aggregation.project("platform", "appVersion")
					.and(ConditionalOperators.ifNull("user.edition").then(PERSONAL))
					.as("edition"),
				Aggregation.group("edition", "platform", "appVersion").count().as("count"));
		return this.mongo.aggregate(aggregation, "devices", Document.class).collectList();
	}

	/** Live linked accounts matching {@code where}, per type. */
	private Mono<Map<String, Long>> linkedAccountCounts(Criteria where) {
		Aggregation aggregation = Aggregation.newAggregation(
				Aggregation.match(Criteria.where("deletedAt").is(null).andOperator(where)),
				Aggregation.group("type").count().as("count"));
		return this.mongo.aggregate(aggregation, "linked_accounts", Document.class)
			.collectMap(row -> String.valueOf(row.getString("_id")), DailyStatsService::number, TreeMap::new);
	}

	/** Personal users whose live Personal linked accounts reach their plan's (limited) maximum. */
	private Mono<Long> personalUsersAtLimit() {
		Aggregation aggregation = Aggregation.newAggregation(
				Aggregation.match(Criteria.where("deletedAt").is(null).and("workspaceId").is(null).and("userId").ne(null)),
				Aggregation.group("userId").count().as("count"));
		return this.mongo.aggregate(aggregation, "linked_accounts", Document.class)
			.collectMap(row -> row.getString("_id"), DailyStatsService::number)
			.flatMap(counts -> counts.isEmpty() ? Mono.just(0L)
					: this.mongo.find(Query.query(Criteria.where("_id").in(counts.keySet())), User.class)
						.filter(user -> user.edition() != User.Edition.BUSINESS)
						.filter(user -> {
							int limit = this.plans.limits(user.planCode()).maxLinkedAccounts();
							return limit != PlanProperties.UNLIMITED && counts.get(user.id()) >= limit;
						})
						.count());
	}

	/** Businesses (not DELETED) by status, seats, non-archived workspaces and those at their linked-account limit. */
	Mono<DailyStats.Businesses> businesses(Instant now) {
		Aggregation perWorkspace = Aggregation.newAggregation(
				Aggregation.match(Criteria.where("deletedAt").is(null).and("workspaceId").ne(null)),
				Aggregation.group("workspaceId").count().as("count"));
		Mono<Map<String, Long>> accounts = this.mongo.aggregate(perWorkspace, "linked_accounts", Document.class)
			.collectMap(row -> row.getString("_id"), DailyStatsService::number);
		Query notDeleted = Query.query(Criteria.where("status").ne(Business.Status.DELETED));
		return this.mongo.find(notDeleted, Business.class).collectList().zipWhen(_ -> accounts).flatMap(found -> {
			List<Business> all = found.getT1();
			Map<String, Business> byId = all.stream().collect(Collectors.toMap(Business::id, b -> b));
			Map<String, Long> byStatus = new TreeMap<>();
			all.forEach(b -> byStatus.merge(String.valueOf(b.status()), 1L, Long::sum));
			Mono<long[]> seats = Flux.fromIterable(all)
				.concatMap(b -> this.business.seats(b, now))
				.reduce(new long[2], (sum, s) -> {
					sum[0] += s.total();
					sum[1] += s.used();
					return sum;
				});
			Mono<List<Workspace>> live = this.mongo.find(Query.query(Criteria.where("archivedAt").is(null)), Workspace.class).collectList();
			return seats.zipWith(live).map(both -> {
				long atLimit = both.getT2().stream().filter(w -> {
					Business b = byId.get(w.businessId());
					if (b == null) {
						return false;
					}
					int limit = this.business.limits(b).linkedAccountsPerWorkspace();
					return limit != PlanProperties.UNLIMITED && found.getT2().getOrDefault(w.id(), 0L) >= limit;
				}).count();
				return new DailyStats.Businesses(byStatus, both.getT1()[0], both.getT1()[1], both.getT2().size(), atLimit);
			});
		});
	}

	/** {@code count} of an aggregation row. */
	static long number(Document row) {
		return ((Number) row.get("count")).longValue();
	}

}
