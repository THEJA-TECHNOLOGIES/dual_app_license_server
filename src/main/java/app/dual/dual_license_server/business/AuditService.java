package app.dual.dual_license_server.business;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import lombok.Builder;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Mono;
import reactor.util.function.Tuples;

import app.dual.dual_license_server.auth.SignInBudget;
import app.dual.dual_license_server.business.dto.response.AuditPageResponse;
import app.dual.dual_license_server.business.mapper.BusinessMapper;
import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.common.exception.ApiException;
import app.dual.dual_license_server.common.exception.ErrorCode;
import app.dual.dual_license_server.common.ratelimit.RateLimiter;
import app.dual.dual_license_server.common.security.CurrentPrincipal;
import app.dual.dual_license_server.common.web.ClientAddress;
import app.dual.dual_license_server.device.Device;
import app.dual.dual_license_server.device.DeviceRepository;
import app.dual.dual_license_server.user.User;
import app.dual.dual_license_server.user.UserRepository;

/**
 * The Business audit log. {@link #record} is called after a successful write, in the same flow,
 * so a failed audit insert fails the request. Device and IP come from the request (the access
 * token's device and {@link ClientAddress#CONTEXT_KEY}). Admins list and export the last 365 days.
 */
@Service
@RequiredArgsConstructor
public class AuditService {

	static final Duration KEPT_VISIBLE = Duration.ofDays(365);

	static final int MAX_PAGE_SIZE = 100;

	static final int MAX_EXPORT_ROWS = 10_000;

	static final String CSV_HEADER = "Time,Who,Role,Action,Target,Workspace,Device,IP address";

	private static final String DELETED_USER = "Deleted user";

	private final AuditEventRepository events;

	private final BusinessMemberRepository members;

	private final WorkspaceMemberRepository workspaceMembers;

	private final WorkspaceRepository workspaces;

	private final UserRepository users;

	private final DeviceRepository devices;

	private final BusinessMapper mapper;

	private final RateLimiter rateLimiter;

	private final ReactiveMongoTemplate mongo;

	private final Clock clock;

	/**
	 * What happened. {@code targetId} is the user id for member targets (so a user filter finds
	 * events about them). {@code deviceId} is needed only without an access token (joining).
	 */
	@Builder
	public record Entry(String businessId, String actorUserId, String action, String targetType, String targetId,
			String targetLabel, String workspaceId, Map<String, Object> details, String reason, String deviceId) {
	}

	/** Appends one event; the actor's role is their Business role, else their role in the workspace, else MEMBER. */
	public Mono<Void> record(Entry entry) {
		Mono<String> name = this.users.findById(entry.actorUserId()).mapNotNull(User::displayName).defaultIfEmpty("");
		Mono<String> role = this.members.findByUserId(entry.actorUserId())
			.mapNotNull(member -> (member.businessRole() != null) ? member.businessRole().name() : null)
			.switchIfEmpty(Mono.defer(() -> (entry.workspaceId() == null) ? Mono.empty()
					: this.workspaceMembers.findByWorkspaceIdAndUserId(entry.workspaceId(), entry.actorUserId())
						.map(w -> w.role().name())))
			.defaultIfEmpty("MEMBER");
		Mono<String> deviceId = (entry.deviceId() != null) ? Mono.just(entry.deviceId())
				: ReactiveSecurityContextHolder.getContext()
					.mapNotNull(context -> (context.getAuthentication() != null
							&& context.getAuthentication().getPrincipal() instanceof CurrentPrincipal principal) ? principal.deviceId() : null);
		Mono<String> device = deviceId.flatMap(this.devices::findById).map(AuditService::deviceLabel).defaultIfEmpty("");
		Mono<String> ip = Mono.deferContextual(context -> Mono.just(context.<String>getOrDefault(ClientAddress.CONTEXT_KEY, "")));
		// One after another: inside a transaction (joining) a Mongo session allows one operation at a time.
		return name.zipWhen(_ -> role)
			.zipWhen(_ -> device)
			.zipWhen(_ -> ip)
			.map(t -> Tuples.of(t.getT1().getT1().getT1(), t.getT1().getT1().getT2(), t.getT1().getT2(), t.getT2()))
			.flatMap(found -> this.events.insert(AuditEvent.builder()
				.id(Ids.newId())
				.businessId(entry.businessId())
				.actorUserId(entry.actorUserId())
				.actorName(blankToNull(found.getT1()))
				.actorRole(found.getT2())
				.action(entry.action())
				.targetType(entry.targetType())
				.targetId(entry.targetId())
				.targetLabel(entry.targetLabel())
				.workspaceId(entry.workspaceId())
				.details((entry.details() == null || entry.details().isEmpty()) ? null : entry.details())
				.reason(entry.reason())
				.deviceLabel(blankToNull(found.getT3()))
				.ip(blankToNull(found.getT4()))
				.createdAt(this.clock.instant())
				.actorType(AuditEvent.ActorType.USER)
				.scope(AuditEvent.Scope.BUSINESS)
				.build()))
			.then();
	}

	/**
	 * Removes a deleted user's name (or masked email) and IP address from the entries about them and
	 * by them; the entries, their ids, actions and dates stay.
	 */
	public Mono<Void> redactUser(String userId) {
		Query target = Query.query(Criteria.where("targetId").is(userId));
		Query actor = Query.query(Criteria.where("actorUserId").is(userId).and("actorType").ne(AuditEvent.ActorType.STAFF));
		Query newOwner = Query.query(Criteria.where("details.toUserId").is(userId));
		return this.mongo.updateMulti(target, new Update().set("targetLabel", DELETED_USER), AuditEvent.class)
			.then(this.mongo.updateMulti(actor, new Update().set("actorName", DELETED_USER).unset("ip"), AuditEvent.class))
			.then(this.mongo.updateMulti(newOwner, new Update().set("details.toName", DELETED_USER), AuditEvent.class))
			.then();
	}

	/**
	 * {@code GET /v1/business/audit}: Owner or Admin. Newest first, last 365 days only; {@code userId}
	 * matches the actor or the target; {@code q} searches actor name and target label.
	 */
	public Mono<AuditPageResponse> list(String userId, String who, String action, String workspaceId, String q, Instant from,
			Instant to, int page, int size) {
		if (page < 0) {
			return Mono.error(BusinessService.badField("page", "must be 0 or more"));
		}
		if (size < 1 || size > MAX_PAGE_SIZE) {
			return Mono.error(BusinessService.badField("size", "must be between 1 and " + MAX_PAGE_SIZE));
		}
		return admin(userId).flatMap(member -> {
			Query query = query(member.businessId(), who, action, workspaceId, q, from, to);
			return workspaceNames(member.businessId()).flatMap(names -> this.mongo
				.find(Query.of(query).with(Sort.by(Sort.Direction.DESC, "createdAt")).skip((long) page * size).limit(size), AuditEvent.class)
				.map(event -> this.mapper.toAuditEvent(event, (event.workspaceId() == null) ? null : names.get(event.workspaceId())))
				.collectList()
				.zipWith(this.mongo.count(query, AuditEvent.class))
				.map(found -> new AuditPageResponse(found.getT1(), found.getT2())));
		});
	}

	/**
	 * {@code GET /v1/business/audit/export}: the same filters as CSV, newest first, at most 10,000
	 * rows; 10 per hour per Business. Cells that a spreadsheet would run as a formula are prefixed with {@code '}.
	 */
	public Mono<String> export(String userId, String who, String action, String workspaceId, String q, Instant from, Instant to) {
		return admin(userId).flatMap(member -> {
			SignInBudget budget = SignInBudget.AUDIT_EXPORT;
			Query query = query(member.businessId(), who, action, workspaceId, q, from, to)
				.with(Sort.by(Sort.Direction.DESC, "createdAt"))
				.limit(MAX_EXPORT_ROWS);
			return this.rateLimiter.check(budget.keyPrefix + member.businessId(), budget.perHour, SignInBudget.WINDOW)
				.then(workspaceNames(member.businessId()))
				.flatMap(names -> this.mongo.find(query, AuditEvent.class)
					.map(event -> csvRow(event.createdAt().toString(), event.actorName(), event.actorRole(), event.action(),
							event.targetLabel(), (event.workspaceId() == null) ? null : names.get(event.workspaceId()),
							event.deviceLabel(), event.ip()))
					.collectList()
					.map(rows -> CSV_HEADER + "\r\n" + String.join("", rows)));
		});
	}

	private Mono<BusinessMember> admin(String userId) {
		return this.members.findByUserId(userId)
			.filter(member -> member.businessRole() == BusinessRole.OWNER || member.businessRole() == BusinessRole.ADMIN)
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.BUSINESS_ROLE_REQUIRED)));
	}

	private Query query(String businessId, String who, String action, String workspaceId, String q, Instant from, Instant to) {
		Instant oldest = this.clock.instant().minus(KEPT_VISIBLE);
		Criteria time = Criteria.where("createdAt").gte((from == null || from.isBefore(oldest)) ? oldest : from);
		if (to != null) {
			time = time.lt(to);
		}
		// Theja staff actions on this Business are not shown in its console.
		List<Criteria> all = new ArrayList<>(List.of(Criteria.where("businessId").is(businessId),
				Criteria.where("scope").ne(AuditEvent.Scope.THEJA), time));
		if (StringUtils.hasText(who)) {
			all.add(new Criteria().orOperator(Criteria.where("actorUserId").is(who), Criteria.where("targetId").is(who)));
		}
		if (StringUtils.hasText(action)) {
			all.add(Criteria.where("action").is(action));
		}
		if (StringUtils.hasText(workspaceId)) {
			all.add(Criteria.where("workspaceId").is(workspaceId));
		}
		if (StringUtils.hasText(q)) {
			Pattern text = Pattern.compile(Pattern.quote(q.trim()), Pattern.CASE_INSENSITIVE);
			all.add(new Criteria().orOperator(Criteria.where("actorName").regex(text), Criteria.where("targetLabel").regex(text)));
		}
		return Query.query(new Criteria().andOperator(all));
	}

	private Mono<Map<String, String>> workspaceNames(String businessId) {
		return this.workspaces.findByBusinessIdOrderByCreatedAtAsc(businessId).collectMap(Workspace::id, Workspace::name);
	}

	/** "Dual App · Android" for the app; "Chrome · macOS" (model and OS the console reported) for the console. */
	static String deviceLabel(Device device) {
		if (device.platform() == Device.Platform.WEB) {
			String browser = StringUtils.hasText(device.model()) ? device.model() : "Browser";
			return StringUtils.hasText(device.osVersion()) ? browser + " · " + device.osVersion() : browser;
		}
		return "Dual App · " + switch (device.platform()) {
			case ANDROID -> "Android";
			case IOS -> "iOS";
			case MACOS -> "macOS";
			case WINDOWS -> "Windows";
			case WEB -> "Web";
		};
	}

	/** One CSV line; cells are quoted and can't be read as formulas. */
	public static String csvRow(String... cells) {
		StringBuilder row = new StringBuilder();
		for (int i = 0; i < cells.length; i++) {
			row.append((i == 0) ? "" : ",").append(csvCell(cells[i]));
		}
		return row.append("\r\n").toString();
	}

	private static String csvCell(String value) {
		if (value == null) {
			return "";
		}
		String cell = (!value.isEmpty() && "=+-@\t\r".indexOf(value.charAt(0)) >= 0) ? "'" + value : value;
		return (cell.contains(",") || cell.contains("\"") || cell.contains("\n") || cell.contains("\r"))
				? "\"" + cell.replace("\"", "\"\"") + "\"" : cell;
	}

	private static String blankToNull(String value) {
		return value.isEmpty() ? null : value;
	}

}
