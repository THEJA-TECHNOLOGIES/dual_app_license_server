package app.dual.dual_license_server.admin;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import lombok.Builder;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.admin.dto.response.AdminAuditPageResponse;
import app.dual.dual_license_server.admin.mapper.AdminMapper;
import app.dual.dual_license_server.business.AuditEvent;
import app.dual.dual_license_server.business.AuditEventRepository;
import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.common.web.ClientAddress;

/**
 * Theja staff actions in {@code audit_events} ({@code actorType} STAFF, {@code scope} THEJA), recorded
 * after each successful write in the same flow, and their listing. Labels only: never identifiers,
 * codes or tokens.
 */
@Service
@RequiredArgsConstructor
public class StaffAuditService {

	private final AuditEventRepository events;

	private final StaffAccess access;

	private final AdminMapper mapper;

	private final ReactiveMongoTemplate mongo;

	private final Clock clock;

	/** What a staff member did; {@code businessId} when the target belongs to a Business. */
	@Builder
	public record Entry(String action, String targetType, String targetId, String targetLabel, String businessId, String reason,
			Map<String, Object> details) {
	}

	public Mono<Void> record(Staff actor, Entry entry) {
		return Mono.deferContextual(context -> this.events.insert(AuditEvent.builder()
			.id(Ids.newId())
			.businessId(entry.businessId())
			.actorUserId(actor.id())
			.actorName(actor.name())
			.actorRole(actor.role().name())
			.action(entry.action())
			.targetType(entry.targetType())
			.targetId(entry.targetId())
			.targetLabel(entry.targetLabel())
			.details((entry.details() == null || entry.details().isEmpty()) ? null : entry.details())
			.reason(entry.reason())
			.ip(context.<String>getOrDefault(ClientAddress.CONTEXT_KEY, null))
			.createdAt(this.clock.instant())
			.actorType(AuditEvent.ActorType.STAFF)
			.scope(AuditEvent.Scope.THEJA)
			.build())).then();
	}

	/**
	 * {@code GET /admin/v1/audit-events}: OWNER sees every event (Business and Theja); SUPPORT and
	 * FINANCE only their own staff actions; VIEWER 403. Newest first.
	 */
	public Mono<AdminAuditPageResponse> list(StaffPrincipal principal, String staffId, String action, String targetType,
			String targetId, String businessId, Instant from, Instant to, int page, int size) {
		return StaffAccess.validPage(page, size)
			.then(this.access.caller(principal, StaffRole.OWNER, StaffRole.SUPPORT, StaffRole.FINANCE))
			.flatMap(caller -> {
				List<Criteria> all = new ArrayList<>();
				if (caller.role() != StaffRole.OWNER) {
					all.add(Criteria.where("actorType").is(AuditEvent.ActorType.STAFF));
					all.add(Criteria.where("actorUserId").is(caller.id()));
				}
				if (StringUtils.hasText(staffId)) {
					all.add(Criteria.where("actorType").is(AuditEvent.ActorType.STAFF));
					all.add(Criteria.where("actorUserId").is(staffId));
				}
				if (StringUtils.hasText(action)) {
					all.add(Criteria.where("action").is(action));
				}
				if (StringUtils.hasText(targetType)) {
					all.add(Criteria.where("targetType").is(targetType));
				}
				if (StringUtils.hasText(targetId)) {
					all.add(Criteria.where("targetId").is(targetId));
				}
				if (StringUtils.hasText(businessId)) {
					all.add(Criteria.where("businessId").is(businessId));
				}
				if (from != null) {
					all.add(Criteria.where("createdAt").gte(from));
				}
				if (to != null) {
					all.add(Criteria.where("createdAt").lt(to));
				}
				Query query = all.isEmpty() ? new Query() : Query.query(new Criteria().andOperator(all));
				return this.mongo.find(Query.of(query).with(Sort.by(Sort.Direction.DESC, "createdAt")).skip((long) page * size).limit(size),
						AuditEvent.class)
					.map(this.mapper::toAuditEvent)
					.collectList()
					.zipWith(this.mongo.count(query, AuditEvent.class))
					.map(found -> new AdminAuditPageResponse(found.getT1(), found.getT2()));
			});
	}

}
