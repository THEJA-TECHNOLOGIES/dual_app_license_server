package app.dual.dual_license_server.admin;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import lombok.RequiredArgsConstructor;
import org.bson.Document;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.aggregation.DateOperators;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.admin.dto.request.SiteSupportRequest;
import app.dual.dual_license_server.admin.dto.response.SiteHealthDomainResponse;
import app.dual.dual_license_server.admin.dto.response.SiteHealthResponse;
import app.dual.dual_license_server.admin.mapper.AdminMapper;
import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.device.Device;
import app.dual.dual_license_server.report.SiteFailure;
import app.dual.dual_license_server.report.SiteSupport;
import app.dual.dual_license_server.report.dto.response.SiteSupportResponse;
import app.dual.dual_license_server.report.mapper.SiteSupportMapper;
import app.dual.dual_license_server.user.UserActivityDay;

/**
 * Theja Admin site health: live aggregations of {@code site_failures} (by {@code receivedAt};
 * default the last 7 days, at most 90) with each domain's site support status; and the site
 * support upsert for OWNER and SUPPORT. User ids are counted, never returned.
 */
@Service
@RequiredArgsConstructor
public class SiteHealthService {

	static final Duration DEFAULT_WINDOW = Duration.ofDays(7);

	static final Duration MAX_WINDOW = Duration.ofDays(90);

	static final int MAX_DOMAINS = 200;

	static final int TOP_VERSIONS = 5;

	static final int LATEST_REPORTS = 20;

	private final StaffAccess access;

	private final StaffAuditService audit;

	private final AdminMapper mapper;

	private final SiteSupportMapper supportMapper;

	private final ReactiveMongoTemplate mongo;

	private final Clock clock;

	private record Window(Instant from, Instant to) {
	}

	/** {@code GET /admin/v1/site-health}: every role; domains by failure count, at most 200. */
	public Mono<SiteHealthResponse> list(StaffPrincipal principal, Instant from, Instant to, Device.Platform platform,
			String appVersion) {
		return window(from, to).flatMap(window -> this.access.caller(principal, StaffRole.values()).then(Mono.defer(() -> {
			Criteria match = Criteria.where("receivedAt").gte(window.from()).lt(window.to()).and("domain").ne(null);
			if (platform != null) {
				match = match.and("platform").is(platform);
			}
			if (StringUtils.hasText(appVersion)) {
				match = match.and("appVersion").is(appVersion.trim());
			}
			return summaries(match, MAX_DOMAINS)
				.map(domains -> new SiteHealthResponse(window.from(), window.to(), domains));
		})));
	}

	/** {@code GET /admin/v1/site-health/{domain}}: every role; totals, daily trend (IST days) and the latest 20 reports. */
	public Mono<SiteHealthDomainResponse> domain(StaffPrincipal principal, String domain, Instant from, Instant to) {
		String host = domain.trim().toLowerCase(Locale.ROOT);
		return window(from, to).flatMap(window -> this.access.caller(principal, StaffRole.values()).then(Mono.defer(() -> {
			Criteria match = Criteria.where("receivedAt").gte(window.from()).lt(window.to()).and("domain").is(host);
			Aggregation daily = Aggregation.newAggregation(Aggregation.match(match),
					Aggregation.project()
						.and(DateOperators.DateToString.dateOf("receivedAt")
							.toString("%Y-%m-%d")
							.withTimezone(DateOperators.Timezone.valueOf(UserActivityDay.ACTIVITY_ZONE.getId())))
						.as("day"),
					Aggregation.group("day").count().as("count"), Aggregation.sort(Sort.Direction.ASC, "_id"));
			Mono<List<SiteHealthDomainResponse.Day>> trend = this.mongo.aggregate(daily, SiteFailure.class, Document.class)
				.map(d -> new SiteHealthDomainResponse.Day(d.getString("_id"), number(d, "count")))
				.collectList();
			Mono<List<SiteHealthDomainResponse.Report>> latest = this.mongo
				.find(Query.query(match).with(Sort.by(Sort.Direction.DESC, "receivedAt")).limit(LATEST_REPORTS), SiteFailure.class)
				.map(this.mapper::toSiteFailureReport)
				.collectList();
			return summaries(match, 1)
				.map(found -> found.isEmpty() ? new SiteHealthResponse.Domain(host, 0, 0, Map.of(), Map.of(), List.of(), null, null)
						: found.getFirst())
				.flatMap(summary -> (summary.supportStatus() != null || summary.count() > 0) ? Mono.just(summary)
						: supportStatus(List.of(host)).map(statuses -> new SiteHealthResponse.Domain(host, 0, 0, Map.of(), Map.of(),
								List.of(), null, statuses.get(host))))
				.zipWhen(_ -> trend)
				.zipWhen(_ -> latest)
				.map(found -> new SiteHealthDomainResponse(window.from(), window.to(), found.getT1().getT1(), found.getT1().getT2(),
						found.getT2()));
		})));
	}

	/**
	 * {@code PUT /admin/v1/site-support} (OWNER, SUPPORT): creates or replaces the entry for the
	 * type or the domain (exactly one, else 400); loginSync defaults to OFF. Audited
	 * {@code site-support.update}.
	 */
	public Mono<SiteSupportResponse> upsert(StaffPrincipal principal, SiteSupportRequest request) {
		if ((request.type() == null) == (request.domain() == null)) {
			return Mono.error(StaffAccess.badField("type", "give exactly one of type or domain"));
		}
		Query query = Query.query((request.type() != null) ? Criteria.where("type").is(request.type())
				: Criteria.where("domain").is(request.domain()));
		SiteSupport.LoginSync loginSync = (request.loginSync() != null) ? request.loginSync() : SiteSupport.LoginSync.OFF;
		List<String> patterns = (request.unsupportedTextPatterns() != null) ? request.unsupportedTextPatterns() : List.of();
		return this.access.caller(principal, StaffRole.OWNER, StaffRole.SUPPORT)
			.flatMap(caller -> this.mongo.findAndModify(query, new Update()
				.set("status", request.status())
				.set("loginSync", loginSync)
				.set("unsupportedTextPatterns", patterns)
				.set("note", StringUtils.hasText(request.note()) ? request.note().trim() : null)
				.set("updatedBy", caller.id())
				.set("updatedAt", this.clock.instant())
				.setOnInsert("_id", Ids.newId()), FindAndModifyOptions.options().upsert(true).returnNew(true), SiteSupport.class)
				.flatMap(saved -> {
					Map<String, Object> details = new LinkedHashMap<>();
					details.put("status", saved.status().name());
					details.put("loginSync", saved.loginSync().name());
					details.put("unsupportedTextPatterns", patterns.size());
					return this.audit.record(caller, StaffAuditService.Entry.builder()
						.action("site-support.update")
						.targetType("site-support")
						.targetId(saved.id())
						.targetLabel((saved.type() != null) ? saved.type().name() : saved.domain())
						.reason(request.reason())
						.details(details)
						.build()).thenReturn(this.supportMapper.toResponse(saved));
				}));
	}

	/** Per-domain totals and breakdowns for {@code match}, most reported first, at most {@code limit} domains. */
	Mono<List<SiteHealthResponse.Domain>> summaries(Criteria match, int limit) {
		Aggregation totals = Aggregation.newAggregation(Aggregation.match(match),
				Aggregation.group("domain").count().as("count").addToSet("userId").as("users").max("receivedAt").as("lastSeen"),
				Aggregation.project("count", "lastSeen").and("users").size().as("users"),
				Aggregation.sort(Sort.by(Sort.Direction.DESC, "count").and(Sort.by("_id"))), Aggregation.limit(limit));
		return this.mongo.aggregate(totals, SiteFailure.class, Document.class).collectList().flatMap(rows -> {
			if (rows.isEmpty()) {
				return Mono.just(List.<SiteHealthResponse.Domain>of());
			}
			List<String> domains = rows.stream().map(d -> d.getString("_id")).toList();
			Criteria top = new Criteria().andOperator(match, Criteria.where("domain").in(domains));
			return breakdown(top, "kind")
				.zipWhen(_ -> breakdown(top, "platform"))
				.zipWhen(_ -> breakdown(top, "appVersion"))
				.zipWhen(_ -> supportStatus(domains))
				.map(found -> {
					Map<String, Map<String, Long>> kinds = found.getT1().getT1().getT1();
					Map<String, Map<String, Long>> platforms = found.getT1().getT1().getT2();
					Map<String, Map<String, Long>> versions = found.getT1().getT2();
					Map<String, SiteSupport.Status> statuses = found.getT2();
					List<SiteHealthResponse.Domain> result = new ArrayList<>();
					for (Document row : rows) {
						String domain = row.getString("_id");
						List<SiteHealthResponse.VersionCount> topVersions = versions.getOrDefault(domain, Map.of())
							.entrySet()
							.stream()
							.sorted(Map.Entry.<String, Long>comparingByValue(Comparator.reverseOrder()).thenComparing(Map.Entry.comparingByKey()))
							.limit(TOP_VERSIONS)
							.map(e -> new SiteHealthResponse.VersionCount(e.getKey(), e.getValue()))
							.toList();
						Date lastSeen = row.getDate("lastSeen");
						result.add(new SiteHealthResponse.Domain(domain, number(row, "count"), number(row, "users"),
								kinds.getOrDefault(domain, Map.of()), platforms.getOrDefault(domain, Map.of()), topVersions,
								(lastSeen == null) ? null : lastSeen.toInstant(), statuses.get(domain)));
					}
					return result;
				});
		});
	}

	/** Counts per domain and value of {@code field} (missing values as "unknown"). */
	private Mono<Map<String, Map<String, Long>>> breakdown(Criteria match, String field) {
		Aggregation grouped = Aggregation.newAggregation(Aggregation.match(match),
				Aggregation.group("domain", field).count().as("count"));
		return this.mongo.aggregate(grouped, SiteFailure.class, Document.class)
			.collect(HashMap::new, (all, d) -> {
				Document id = d.get("_id", Document.class);
				Object value = id.get(field);
				all.computeIfAbsent(id.getString("domain"), _ -> new LinkedHashMap<>())
					.merge((value == null) ? "unknown" : value.toString(), number(d, "count"), Long::sum);
			});
	}

	private Mono<Map<String, SiteSupport.Status>> supportStatus(List<String> domains) {
		return this.mongo.find(Query.query(Criteria.where("domain").in(domains)), SiteSupport.class)
			.collectMap(SiteSupport::domain, SiteSupport::status);
	}

	private Mono<Window> window(Instant from, Instant to) {
		Instant end = (to != null) ? to : this.clock.instant();
		Instant start = (from != null) ? from : end.minus(DEFAULT_WINDOW);
		if (!start.isBefore(end)) {
			return Mono.error(StaffAccess.badField("from", "must be before to"));
		}
		if (Duration.between(start, end).compareTo(MAX_WINDOW) > 0) {
			return Mono.error(StaffAccess.badField("from", "the window can be at most 90 days"));
		}
		return Mono.just(new Window(start, end));
	}

	private static long number(Document document, String key) {
		Object value = document.get(key);
		return (value instanceof Number n) ? n.longValue() : 0;
	}

}
