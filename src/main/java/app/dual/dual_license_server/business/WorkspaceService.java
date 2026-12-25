package app.dual.dual_license_server.business;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import lombok.RequiredArgsConstructor;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.transaction.reactive.TransactionalOperator;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.util.function.Tuple2;
import reactor.util.function.Tuples;

import app.dual.dual_license_server.business.BusinessLocks.Locks;
import app.dual.dual_license_server.business.BusinessService.Caller;
import app.dual.dual_license_server.business.dto.request.UpdateWorkspaceRequest;
import app.dual.dual_license_server.business.dto.request.WorkspaceGrantRequest;
import app.dual.dual_license_server.business.dto.request.WorkspaceRequest;
import app.dual.dual_license_server.business.dto.response.UsageResponse;
import app.dual.dual_license_server.business.dto.response.WorkspaceMemberResponse;
import app.dual.dual_license_server.business.dto.response.WorkspaceResponse;
import app.dual.dual_license_server.business.dto.response.WorkspacesResponse;
import app.dual.dual_license_server.business.mapper.BusinessMapper;
import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.common.PlanProperties;
import app.dual.dual_license_server.common.exception.ApiException;
import app.dual.dual_license_server.common.exception.ErrorCode;
import app.dual.dual_license_server.linkedaccount.LinkedAccount;
import app.dual.dual_license_server.linkedaccount.LinkedAccountRepository;
import app.dual.dual_license_server.user.ProductEvent;
import app.dual.dual_license_server.user.ProductEventService;
import app.dual.dual_license_server.user.User;
import app.dual.dual_license_server.user.UserRepository;

/**
 * Workspaces (a Business's customers) and workspace roles. Owners and Admins manage every
 * workspace through their Business role; a MANAGER manages only workspaces where they have that
 * role; everyone else gets 403 {@code /problems/business-role-required}. The Business is always
 * the caller's own; another Business's workspace is 404 {@code /problems/workspace-not-found}.
 * Every change to a member's workspace access sets their {@code accessChangedAt}.
 */
@Service
@RequiredArgsConstructor
public class WorkspaceService {

	static final Duration RESTORE_WINDOW = Duration.ofDays(30);

	private static final int MAX_NAME = 80;

	private final BusinessService business;

	private final WorkspaceRepository workspaces;

	private final WorkspaceMemberRepository workspaceMembers;

	private final BusinessMemberRepository members;

	private final LinkedAccountRepository linkedAccounts;

	private final UserRepository users;

	private final BusinessMapper mapper;

	private final ReactiveMongoTemplate mongo;

	private final TransactionalOperator transactional;

	private final ProductEventService productEvents;

	private final BusinessLocks locks;

	private final AuditService audit;

	private final Clock clock;

	/**
	 * A workspace the caller may manage, its live linked-account limit (-1 = unlimited) and the
	 * types the Business policy allows.
	 */
	public record Managed(Workspace workspace, int linkedAccountLimit, Set<LinkedAccount.Type> businessAllowedTypes) {
	}

	/** A workspace whose linked accounts a member uses, with their role there (or OWNER/ADMIN). */
	public record Usable(Workspace workspace, String myRole) {
	}

	/** What a Business member's Dual App syncs: usable workspaces and when their access last changed. */
	public record Access(List<Usable> workspaces, Instant accessChangedAt) {
	}

	/**
	 * {@code GET /v1/business/workspaces}: Owner and Admin get all (archived ones with
	 * {@code archived=true}); a MANAGER gets the non-archived workspaces they manage.
	 */
	public Mono<WorkspacesResponse> list(String userId, boolean archived) {
		return this.business.caller(userId).flatMap(caller -> {
			Business b = caller.business();
			Flux<Workspace> all = this.workspaces.findByBusinessIdOrderByCreatedAtAsc(b.id())
				.filter(w -> (w.archivedAt() != null) == archived);
			Flux<Workspace> visible = isAdmin(caller) ? all : managedIds(userId).flatMapMany(ids -> ids.isEmpty()
					? Flux.error(new ApiException(ErrorCode.BUSINESS_ROLE_REQUIRED))
					: all.filter(w -> w.archivedAt() == null && ids.contains(w.id())));
			return this.locks.locks(b).flatMapMany(locks -> visible.concatMap(w -> toResponse(b, w, locks)))
				.collectList()
				.zipWith(this.workspaces.countByBusinessIdAndArchivedAtIsNull(b.id()))
				.map(found -> new WorkspacesResponse(found.getT1(),
						new UsageResponse(found.getT2(), this.business.limits(b).workspaces())));
		});
	}

	/**
	 * {@code POST /v1/business/workspaces}: Owner or Admin; within the workspace limit (409
	 * {@code /problems/plan-limit}); the optional manager must be an active member, not Billing.
	 */
	public Mono<WorkspaceResponse> create(String userId, WorkspaceRequest request) {
		return this.business.caller(userId, BusinessRole.OWNER, BusinessRole.ADMIN).flatMap(caller -> {
			Business b = caller.business();
			String name = validName(request.name());
			Instant now = this.clock.instant();
			Workspace workspace = Workspace.builder()
				.id(Ids.newId())
				.businessId(b.id())
				.name(name)
				.notes(StringUtils.hasText(request.notes()) ? request.notes().trim() : null)
				.color(request.color())
				.allowedTypes((request.allowedTypes() == null) ? b.policyOrDefault().allowedTypes()
						: allowedByPolicy(b, request.allowedTypes()))
				.createdBy(userId)
				.createdAt(now)
				.updatedAt(now)
				.build();
			Mono<Optional<BusinessMember>> manager = (request.managerUserId() == null) ? Mono.just(Optional.empty())
					: assignable(b.id(), request.managerUserId()).map(Optional::of);
			return nameFree(b.id(), name, null).then(withinWorkspaceLimit(b, userId))
				.then(manager)
				.flatMap(found -> this.transactional.transactional(this.workspaces.insert(workspace)
					.then(found.map(m -> grant(workspace, m.userId(), WorkspaceRole.MANAGER, userId, now)).orElse(Mono.empty())))
					.then(audit(caller, "workspace.create", workspace, null))
					.then(found.map(m -> auditMember(caller, "workspace.member-set", workspace, m.userId(),
							Map.of("role", WorkspaceRole.MANAGER.name()))).orElse(Mono.empty())))
				.then(Mono.defer(() -> toResponse(b, workspace)));
		});
	}

	/** {@code GET /v1/business/workspaces/{id}}: Owner, Admin (archived too) or its MANAGERs. */
	public Mono<WorkspaceResponse> get(String userId, String workspaceId) {
		return caller(userId).flatMap(caller -> manageable(caller, workspaceId, true)
			.flatMap(workspace -> toResponse(caller.business(), workspace)));
	}

	/**
	 * {@code PATCH /v1/business/workspaces/{id}}: Owner, Admin or its MANAGERs; null fields stay.
	 * Narrowing {@code allowedTypes} deletes nothing. A locked one is 409 {@code /problems/plan-limit-locked}.
	 */
	public Mono<WorkspaceResponse> update(String userId, String workspaceId, UpdateWorkspaceRequest request) {
		return caller(userId).flatMap(caller -> manageable(caller, workspaceId, false)
			.delayUntil(found -> this.locks.requireUnlocked(caller.business(), List.of(found.id()))).flatMap(workspace -> {
			Workspace w = workspace;
			Mono<Void> nameCheck = Mono.empty();
			if (request.name() != null) {
				String name = validName(request.name());
				nameCheck = nameFree(w.businessId(), name, w.id());
				w = w.withName(name);
			}
			if (request.notes() != null) {
				w = w.withNotes(request.notes().isBlank() ? null : request.notes().trim());
			}
			if (request.color() != null) {
				w = w.withColor(request.color());
			}
			if (request.allowedTypes() != null) {
				w = w.withAllowedTypes(allowedByPolicy(caller.business(), request.allowedTypes()));
			}
			Workspace changed = w.withUpdatedAt(this.clock.instant());
			List<String> fields = new ArrayList<>();
			if (request.name() != null) {
				fields.add("name");
			}
			if (request.notes() != null) {
				fields.add("notes");
			}
			if (request.color() != null) {
				fields.add("color");
			}
			if (request.allowedTypes() != null) {
				fields.add("allowedTypes");
			}
			return nameCheck.then(this.workspaces.save(changed))
				.flatMap(saved -> audit(caller, "workspace.update", saved, Map.of("fields", fields))
					.then(toResponse(caller.business(), saved)));
		}));
	}

	/** {@code POST .../archive}: Owner or Admin. Hides the workspace and its linked accounts from members. */
	public Mono<Void> archive(String userId, String workspaceId) {
		return adminWorkspace(userId, workspaceId).flatMap(found -> {
			Workspace workspace = found.getT2();
			if (workspace.archivedAt() != null) {
				return Mono.empty();
			}
			Instant now = this.clock.instant();
			return this.workspaces.save(workspace.withArchivedAt(now).withUpdatedAt(now))
				.then(touchWorkspace(workspace, now))
				.then(audit(found.getT1(), "workspace.archive", workspace, null));
		});
	}

	/**
	 * {@code POST .../restore}: Owner or Admin; within 30 days of archiving (409
	 * {@code /problems/restore-window-passed}), the workspace limit and a free name.
	 */
	public Mono<Void> restore(String userId, String workspaceId) {
		return adminWorkspace(userId, workspaceId).flatMap(found -> {
			Workspace workspace = found.getT2();
			if (workspace.archivedAt() == null) {
				return Mono.empty();
			}
			Instant now = this.clock.instant();
			if (workspace.archivedAt().plus(RESTORE_WINDOW).isBefore(now)) {
				return Mono.error(new ApiException(ErrorCode.RESTORE_WINDOW_PASSED));
			}
			return nameFree(workspace.businessId(), workspace.name(), workspace.id())
				.then(withinWorkspaceLimit(found.getT1().business(), userId))
				.then(this.workspaces.save(workspace.withArchivedAt(null).withUpdatedAt(now)))
				.then(touchWorkspace(workspace, now))
				.then(audit(found.getT1(), "workspace.restore", workspace, null));
		});
	}

	/**
	 * {@code GET .../members}: Owner, Admin or its MANAGERs. Members with a workspace role, plus
	 * Owners and Admins marked as having access through their Business role.
	 */
	public Mono<List<WorkspaceMemberResponse>> members(String userId, String workspaceId) {
		return caller(userId).flatMap(caller -> manageable(caller, workspaceId, true)
			.flatMap(workspace -> this.members.findByBusinessId(workspace.businessId())
				.collectMap(BusinessMember::userId)
				.zipWith(this.workspaceMembers.findByWorkspaceId(workspace.id()).collectMap(WorkspaceMember::userId,
						WorkspaceMember::role, LinkedHashMap::new))
				.flatMap(found -> {
					Map<String, BusinessMember> businessMembers = found.getT1();
					Map<String, WorkspaceRole> roles = found.getT2();
					List<String> userIds = new ArrayList<>(roles.keySet());
					businessMembers.values()
						.stream()
						.filter(m -> isAdmin(m.businessRole()) && !roles.containsKey(m.userId()))
						.forEach(m -> userIds.add(m.userId()));
					return Flux.fromIterable(userIds)
						.filter(businessMembers::containsKey)
						.concatMap(id -> this.users.findById(id).map(user -> {
							BusinessMember member = businessMembers.get(id);
							return this.mapper.toWorkspaceMember(user, member, roles.get(id), isAdmin(member.businessRole()));
						}))
						.collectList();
				})));
	}

	/**
	 * {@code PUT .../members/{userId}}: Owner, Admin or its MANAGERs give or change a workspace
	 * role. The target must be a member of this Business (404) who is active and not Billing (409
	 * {@code /problems/invalid-workspace-member}), the workspace not locked (409
	 * {@code /problems/plan-limit-locked}).
	 */
	public Mono<Void> putMember(String userId, String workspaceId, String targetUserId, WorkspaceRole role) {
		return caller(userId).flatMap(caller -> manageable(caller, workspaceId, false)
			.delayUntil(workspace -> this.locks.requireUnlocked(caller.business(), List.of(workspace.id())))
			.flatMap(workspace -> assignable(workspace.businessId(), targetUserId)
				.then(grant(workspace, targetUserId, role, userId, this.clock.instant()))
				.then(auditMember(caller, "workspace.member-set", workspace, targetUserId, Map.of("role", role.name())))));
	}

	/** {@code DELETE .../members/{userId}}: removes the workspace role (404 if there is none). */
	public Mono<Void> deleteMember(String userId, String workspaceId, String targetUserId) {
		return caller(userId).flatMap(caller -> manageable(caller, workspaceId, false)
			.flatMap(workspace -> this.workspaceMembers.findByWorkspaceIdAndUserId(workspace.id(), targetUserId)
				.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.MEMBER_NOT_FOUND)))
				.flatMap(role -> this.workspaceMembers.delete(role)
					.then(touch(List.of(targetUserId), this.clock.instant()))
					.then(auditMember(caller, "workspace.member-remove", workspace, targetUserId, null)))));
	}

	/**
	 * {@code PUT /v1/business/members/{userId}/workspace-roles}: Owner or Admin replace all of a
	 * member's workspace roles in one transaction (missing workspaces = no access). Each
	 * workspace must be a non-archived one of this Business; a new or changed role in a locked one
	 * is 409 {@code /problems/plan-limit-locked} (unchanged and removed roles are fine).
	 */
	public Mono<Void> setRoles(String userId, String targetUserId, List<WorkspaceGrantRequest> grants) {
		List<WorkspaceGrantRequest> wanted = (grants == null) ? List.of() : grants;
		Set<String> ids = new HashSet<>();
		for (WorkspaceGrantRequest grant : wanted) {
			if (grant == null || !StringUtils.hasText(grant.workspaceId()) || grant.role() == null) {
				return Mono.error(BusinessService.badField("workspaceRoles", "each entry needs workspaceId and role"));
			}
			if (!ids.add(grant.workspaceId())) {
				return Mono.error(BusinessService.badField("workspaceRoles", "a workspace may appear only once"));
			}
		}
		return this.business.caller(userId, BusinessRole.OWNER, BusinessRole.ADMIN).flatMap(caller -> {
			String businessId = caller.business().id();
			Mono<BusinessMember> target = wanted.isEmpty() ? member(businessId, targetUserId) : assignable(businessId, targetUserId);
			Instant now = this.clock.instant();
			Mono<Map<String, WorkspaceRole>> before = this.workspaceMembers.findByUserId(targetUserId)
				.collectMap(WorkspaceMember::workspaceId, WorkspaceMember::role);
			return target.then(liveWorkspaces(businessId, ids)).zipWith(before)
				.delayUntil(found -> this.locks.requireUnlocked(caller.business(), wanted.stream()
					.filter(grant -> found.getT2().get(grant.workspaceId()) != grant.role())
					.map(WorkspaceGrantRequest::workspaceId)
					.toList()))
				.flatMap(found -> this.transactional.transactional(this.workspaceMembers.deleteByUserId(targetUserId)
					.thenMany(Flux.fromIterable(wanted))
					.concatMap(grant -> this.workspaceMembers.insert(newRole(found.getT1().get(grant.workspaceId()), targetUserId,
							grant.role(), userId, now)))
					.then(touch(List.of(targetUserId), now)))
					// One event per workspace whose role changed or went.
					.thenMany(Flux.fromIterable(wanted))
					.filter(grant -> found.getT2().get(grant.workspaceId()) != grant.role())
					.concatMap(grant -> auditMember(caller, "workspace.member-set", found.getT1().get(grant.workspaceId()),
							targetUserId, Map.of("role", grant.role().name())))
					.thenMany(this.workspaces.findAllById(found.getT2().keySet()))
					.filter(workspace -> !ids.contains(workspace.id()))
					.concatMap(workspace -> auditMember(caller, "workspace.member-remove", workspace, targetUserId, null))
					.then());
		});
	}

	/**
	 * A workspace the caller may manage (for linked accounts): Owner or Admin, or its MANAGER;
	 * non-archived only.
	 */
	public Mono<Managed> manageable(String userId, String workspaceId) {
		return caller(userId).flatMap(caller -> manageable(caller, workspaceId, false)
			.map(workspace -> new Managed(workspace, this.business.limits(caller.business()).linkedAccountsPerWorkspace(),
					caller.business().policyOrDefault().allowedTypes())));
	}

	/**
	 * The non-archived workspaces the caller manages by id: all for Owner and Admin, their own
	 * for a MANAGER; anyone else gets 403 {@code /problems/business-role-required}.
	 */
	public Mono<Map<String, Workspace>> manageableWorkspaces(String userId) {
		return caller(userId).flatMap(caller -> {
			Flux<Workspace> live = this.workspaces.findByBusinessIdOrderByCreatedAtAsc(caller.business().id())
				.filter(w -> w.archivedAt() == null);
			Mono<Map<String, Workspace>> found = isAdmin(caller) ? live.collectMap(Workspace::id)
					: managedIds(userId).flatMap(ids -> live.filter(w -> ids.contains(w.id())).collectMap(Workspace::id));
			return found.filter(map -> isAdmin(caller) || !map.isEmpty())
				.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.BUSINESS_ROLE_REQUIRED)));
		});
	}

	/**
	 * The non-archived workspaces whose linked accounts a Business member uses: all for Owner and
	 * Admin, those with a workspace role otherwise (none for Billing).
	 */
	public Mono<Access> usable(String userId) {
		return this.members.findByUserId(userId).flatMap(member -> {
			Flux<Workspace> live = this.workspaces.findByBusinessIdOrderByCreatedAtAsc(member.businessId())
				.filter(w -> w.archivedAt() == null);
			Mono<List<Usable>> usable = isAdmin(member.businessRole())
					? live.map(w -> new Usable(w, member.businessRole().name())).collectList()
					: this.workspaceMembers.findByUserId(userId)
						.collectMap(WorkspaceMember::workspaceId, WorkspaceMember::role)
						.flatMap(roles -> live.filter(w -> roles.containsKey(w.id()))
							.map(w -> new Usable(w, roles.get(w.id()).name()))
							.collectList());
			return usable.map(list -> new Access(list, member.accessChangedAt()));
		}).defaultIfEmpty(new Access(List.of(), null));
	}

	/** What is locked in the caller's Business. */
	public Mono<Locks> locks(String userId) {
		return caller(userId).flatMap(caller -> this.locks.locks(caller.business()));
	}

	private Mono<Caller> caller(String userId) {
		return this.business.caller(userId);
	}

	/**
	 * The workspace of the caller's Business (404 otherwise, and for an archived one unless
	 * {@code includeArchived} and the caller is Owner or Admin); a non-admin must be its MANAGER
	 * (403).
	 */
	private Mono<Workspace> manageable(Caller caller, String workspaceId, boolean includeArchived) {
		boolean admin = isAdmin(caller);
		return this.workspaces.findById(workspaceId)
			.filter(w -> w.businessId().equals(caller.business().id()) && (w.archivedAt() == null || (includeArchived && admin)))
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.WORKSPACE_NOT_FOUND)))
			.flatMap(w -> admin ? Mono.just(w)
					: this.workspaceMembers.findByWorkspaceIdAndUserId(w.id(), caller.member().userId())
						.filter(role -> role.role() == WorkspaceRole.MANAGER)
						.map(_ -> w)
						.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.BUSINESS_ROLE_REQUIRED))));
	}

	/** The caller (Owner or Admin) and a workspace of their Business, archived or not. */
	private Mono<Tuple2<Caller, Workspace>> adminWorkspace(String userId, String workspaceId) {
		return this.business.caller(userId, BusinessRole.OWNER, BusinessRole.ADMIN)
			.flatMap(caller -> this.workspaces.findById(workspaceId)
				.filter(w -> w.businessId().equals(caller.business().id()))
				.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.WORKSPACE_NOT_FOUND)))
				.map(w -> Tuples.of(caller, w)));
	}

	private Mono<WorkspaceResponse> toResponse(Business b, Workspace workspace) {
		return this.locks.locks(b).flatMap(locks -> toResponse(b, workspace, locks));
	}

	private Mono<WorkspaceResponse> toResponse(Business b, Workspace workspace, Locks locks) {
		return this.linkedAccounts.countByWorkspaceIdAndDeletedAtIsNull(workspace.id())
			.zipWith(this.workspaceMembers.findByWorkspaceId(workspace.id()).collectList())
			.flatMap(found -> Flux.fromIterable(found.getT2())
				.filter(role -> role.role() == WorkspaceRole.MANAGER)
				.concatMap(role -> this.users.findById(role.userId()).map(this.mapper::toManager))
				.collectList()
				.map(managers -> this.mapper.toWorkspace(workspace,
						new UsageResponse(found.getT1(), this.business.limits(b).linkedAccountsPerWorkspace()),
						found.getT2().size(), managers, locks.workspaceIds().contains(workspace.id()))));
	}

	/** Gives or changes {@code targetUserId}'s role in {@code workspace} and records the access change. */
	private Mono<Void> grant(Workspace workspace, String targetUserId, WorkspaceRole role, String by, Instant now) {
		return this.workspaceMembers.findByWorkspaceIdAndUserId(workspace.id(), targetUserId)
			.map(existing -> existing.withRole(role))
			.defaultIfEmpty(newRole(workspace, targetUserId, role, by, now))
			.flatMap(this.workspaceMembers::save)
			.then(touch(List.of(targetUserId), now));
	}

	private static WorkspaceMember newRole(Workspace workspace, String userId, WorkspaceRole role, String by, Instant now) {
		return WorkspaceMember.builder()
			.id(Ids.newId())
			.workspaceId(workspace.id())
			.businessId(workspace.businessId())
			.userId(userId)
			.role(role)
			.addedBy(by)
			.addedAt(now)
			.build();
	}

	/** Archiving or restoring changes access for its members and for every Owner and Admin. */
	private Mono<Void> touchWorkspace(Workspace workspace, Instant now) {
		return this.workspaceMembers.findByWorkspaceId(workspace.id())
			.map(WorkspaceMember::userId)
			.concatWith(this.members.findByBusinessId(workspace.businessId())
				.filter(m -> isAdmin(m.businessRole()))
				.map(BusinessMember::userId))
			.collectList()
			.flatMap(userIds -> touch(userIds, now));
	}

	private Mono<Void> touch(List<String> userIds, Instant now) {
		return this.mongo.updateMulti(Query.query(Criteria.where("userId").in(userIds)),
				new Update().set("accessChangedAt", now), BusinessMember.class)
			.then();
	}

	private Mono<BusinessMember> member(String businessId, String userId) {
		return this.members.findByBusinessIdAndUserId(businessId, userId)
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.MEMBER_NOT_FOUND)));
	}

	/** A member of this Business (404) who may get workspace roles: active and not Billing (409). */
	private Mono<BusinessMember> assignable(String businessId, String userId) {
		return member(businessId, userId).flatMap(m -> (m.status() == BusinessMember.Status.ACTIVE
				&& m.businessRole() != BusinessRole.BILLING) ? Mono.just(m)
						: Mono.error(new ApiException(ErrorCode.INVALID_WORKSPACE_MEMBER)));
	}

	/** The named non-archived workspaces of the Business by id; 404 if any is missing. */
	private Mono<Map<String, Workspace>> liveWorkspaces(String businessId, Set<String> ids) {
		return Flux.fromIterable(ids)
			.concatMap(id -> this.workspaces.findById(id)
				.filter(w -> w.businessId().equals(businessId) && w.archivedAt() == null)
				.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.WORKSPACE_NOT_FOUND))))
			.collectMap(Workspace::id);
	}

	private Mono<Set<String>> managedIds(String userId) {
		return this.workspaceMembers.findByUserId(userId)
			.filter(role -> role.role() == WorkspaceRole.MANAGER)
			.map(WorkspaceMember::workspaceId)
			.collect(Collectors.toSet());
	}

	/** 409 {@code /problems/workspace-name-taken} when another non-archived workspace has this name (case ignored). */
	private Mono<Void> nameFree(String businessId, String name, String exceptId) {
		return this.workspaces.findByBusinessIdOrderByCreatedAtAsc(businessId)
			.filter(w -> w.archivedAt() == null && !w.id().equals(exceptId) && w.name().equalsIgnoreCase(name))
			.hasElements()
			.flatMap(taken -> taken ? Mono.error(new ApiException(ErrorCode.WORKSPACE_NAME_TAKEN)) : Mono.empty());
	}

	/** 409 {@code /problems/plan-limit} (with {@code limit}) when the non-archived workspaces fill the limit. */
	private Mono<Void> withinWorkspaceLimit(Business b, String userId) {
		int limit = this.business.limits(b).workspaces();
		if (limit == PlanProperties.UNLIMITED) {
			return Mono.empty();
		}
		return this.workspaces.countByBusinessIdAndArchivedAtIsNull(b.id())
			.flatMap(count -> (count >= limit)
					? this.productEvents.limitHit(userId, ProductEvent.Type.PLAN_LIMIT_HIT, "WORKSPACES", null)
						.then(Mono.error(new ApiException(ErrorCode.PLAN_LIMIT,
					"Your plan allows " + limit + " workspace(s). Archive one or upgrade to add another.")
				.with("limit", limit))) : Mono.empty());
	}

	private Mono<Void> audit(Caller caller, String action, Workspace workspace, Map<String, Object> details) {
		return this.audit.record(AuditService.Entry.builder()
			.businessId(caller.business().id())
			.actorUserId(caller.member().userId())
			.action(action)
			.targetType("WORKSPACE")
			.targetId(workspace.id())
			.targetLabel(workspace.name())
			.workspaceId(workspace.id())
			.details(details)
			.build());
	}

	private Mono<Void> auditMember(Caller caller, String action, Workspace workspace, String targetUserId,
			Map<String, Object> details) {
		return this.users.findById(targetUserId)
			.mapNotNull(User::displayName)
			.defaultIfEmpty("")
			.flatMap(name -> this.audit.record(AuditService.Entry.builder()
				.businessId(caller.business().id())
				.actorUserId(caller.member().userId())
				.action(action)
				.targetType("MEMBER")
				.targetId(targetUserId)
				.targetLabel(name.isEmpty() ? null : name)
				.workspaceId(workspace.id())
				.details(details)
				.build()));
	}

	/** Workspace types must be a subset of the Business policy's (400 otherwise). */
	private static Set<LinkedAccount.Type> allowedByPolicy(Business b, Set<LinkedAccount.Type> types) {
		if (!b.policyOrDefault().allowedTypes().containsAll(types)) {
			throw BusinessService.badField("allowedTypes", "must be among the Business's allowed types");
		}
		return types;
	}

	private static String validName(String name) {
		String trimmed = BusinessService.requireText(name, "name");
		if (trimmed.length() > MAX_NAME) {
			throw BusinessService.badField("name", "size must be between 1 and " + MAX_NAME);
		}
		return trimmed;
	}

	private static boolean isAdmin(Caller caller) {
		return isAdmin(caller.role());
	}

	private static boolean isAdmin(BusinessRole role) {
		return role == BusinessRole.OWNER || role == BusinessRole.ADMIN;
	}

}
