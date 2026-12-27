package app.dual.dual_license_server.linkedaccount;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.util.function.Tuple2;
import reactor.util.function.Tuples;

import app.dual.dual_license_server.auth.SignInBudget;
import app.dual.dual_license_server.billing.PlanCatalog;
import app.dual.dual_license_server.business.AuditService;
import app.dual.dual_license_server.business.BusinessLocks.Locks;
import app.dual.dual_license_server.business.Workspace;
import app.dual.dual_license_server.business.WorkspaceService;
import app.dual.dual_license_server.business.WorkspaceService.Access;
import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.common.PlanProperties;
import app.dual.dual_license_server.common.exception.ApiException;
import app.dual.dual_license_server.common.exception.ErrorCode;
import app.dual.dual_license_server.common.ratelimit.RateLimiter;
import app.dual.dual_license_server.common.security.DataCipher;
import app.dual.dual_license_server.device.DeviceService;
import app.dual.dual_license_server.linkedaccount.LinkedAccount.Type;
import app.dual.dual_license_server.linkedaccount.dto.request.BusinessLinkedAccountRequest;
import app.dual.dual_license_server.linkedaccount.dto.request.LinkedAccountOrderRequest;
import app.dual.dual_license_server.linkedaccount.dto.request.LinkedAccountRequest;
import app.dual.dual_license_server.linkedaccount.dto.request.UpdateBusinessLinkedAccountRequest;
import app.dual.dual_license_server.linkedaccount.dto.response.BusinessLinkedAccountResponse;
import app.dual.dual_license_server.linkedaccount.dto.response.LinkedAccountListResponse;
import app.dual.dual_license_server.linkedaccount.dto.response.LinkedAccountResponse;
import app.dual.dual_license_server.linkedaccount.dto.response.SyncWorkspaceResponse;
import app.dual.dual_license_server.linkedaccount.mapper.LinkedAccountMapper;
import app.dual.dual_license_server.user.ProductEvent;
import app.dual.dual_license_server.user.ProductEventService;
import app.dual.dual_license_server.user.User;
import app.dual.dual_license_server.user.UserService;

/**
 * The user's synced linked-account list. Writes are last-version-wins per item (the app raises
 * {@code version} on each change), deletes win over updates, and the plan's
 * {@code max-linked-accounts} applies only to creating, so a downgrade never removes anything.
 * Business members sync the linked accounts of their workspaces instead; those are managed under
 * {@code /v1/business} by Owners, Admins and the workspaces' MANAGERs.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LinkedAccountService {

	/** How long tombstones are kept (the TTL on {@code deletedAt}); an older {@code since} gets the full list. */
	static final Duration SYNC_WINDOW = Duration.ofDays(90);

	private static final int MAX_LABEL = 60;

	private static final String UUID_PATTERN = "^[0-9a-fA-F]{8}-([0-9a-fA-F]{4}-){3}[0-9a-fA-F]{12}$";

	private final LinkedAccountRepository accounts;

	private final ReactiveMongoTemplate mongo;

	private final UserService users;

	private final PlanCatalog plans;

	private final DataCipher cipher;

	private final LinkedAccountMapper mapper;

	private final RateLimiter rateLimiter;

	private final WorkspaceService workspaces;

	private final LinkedAccountDeviceRepository accountDevices;

	private final DeviceService devices;

	private final AuditService audit;

	private final ProductEventService productEvents;

	private final Clock clock;

	/**
	 * Live list by {@code order} ({@code full}), or everything changed since {@code since} with
	 * tombstones. A Business member gets their usable workspaces' linked accounts and the
	 * {@code workspaces} list; the full list when their access changed after {@code since}. The
	 * workspaces and the locked ids are the whole current state on every sync, as locks change
	 * without the items changing.
	 */
	public Mono<LinkedAccountListResponse> list(String userId, Instant since) {
		log.info("Listing linked accounts: userId={}, since={}", userId, since);
		Instant now = this.clock.instant();
		boolean full = since == null || since.isBefore(now.minus(SYNC_WINDOW));
		return this.users.findById(userId)
			.filter(user -> user.edition() == User.Edition.BUSINESS)
			.flatMap(_ -> workspaceList(userId, since, now, full))
			.switchIfEmpty(Mono.defer(() -> list(userId, since, now, full)));
	}

	private Mono<LinkedAccountListResponse> workspaceList(String userId, Instant since, Instant now, boolean tooOld) {
		return this.workspaces.usable(userId).flatMap(access -> {
			boolean full = tooOld || (access.accessChangedAt() != null && !access.accessChangedAt().isBefore(since));
			List<String> ids = access.workspaces().stream().map(usable -> usable.workspace().id()).toList();
			Flux<LinkedAccount> items = full ? this.accounts.findByWorkspaceIdInAndDeletedAtIsNull(ids, Sort.by("order", "createdAt"))
					: this.accounts.findByWorkspaceIdInAndUpdatedAtGreaterThanEqual(ids, since, Sort.by("updatedAt"));
			Mono<Locks> locks = ids.isEmpty() ? Mono.just(Locks.NONE) : this.workspaces.locks(userId);
			return locks.flatMap(locked -> items.map(account -> toResponse(account, locked.linkedAccountIds().contains(account.id())))
				.collectList()
				.zipWith(workspaces(access, locked))
				.zipWith(lockedIds(ids, locked), (found, lockedIds) -> new LinkedAccountListResponse(found.getT1(), now, full,
						found.getT2(), lockedIds)));
		});
	}

	private Mono<List<SyncWorkspaceResponse>> workspaces(Access access, Locks locks) {
		return Flux.fromIterable(access.workspaces())
			.concatMap(usable -> this.accounts.countByWorkspaceIdAndDeletedAtIsNull(usable.workspace().id())
				.map(count -> this.mapper.toSyncWorkspace(usable.workspace(), usable.myRole(), count,
						locks.workspaceIds().contains(usable.workspace().id()))))
			.collectList();
	}

	/** The locked linked accounts in these workspaces only: a member never learns ids of others. */
	private Mono<List<String>> lockedIds(List<String> workspaceIds, Locks locks) {
		if (locks.linkedAccountIds().isEmpty()) {
			return Mono.just(List.of());
		}
		return this.accounts.findByWorkspaceIdInAndDeletedAtIsNull(workspaceIds, Sort.by("createdAt"))
			.map(LinkedAccount::id)
			.filter(locks.linkedAccountIds()::contains)
			.collectList();
	}

	/**
	 * {@code GET /v1/business/linked-accounts}: live linked accounts of the workspaces the caller
	 * manages, optionally filtered.
	 */
	public Mono<List<BusinessLinkedAccountResponse>> businessList(String userId, String workspaceId, Type type, String addedBy) {
		Mono<Map<String, Workspace>> managed = (workspaceId == null) ? this.workspaces.manageableWorkspaces(userId)
				: this.workspaces.manageable(userId, workspaceId).map(found -> Map.of(found.workspace().id(), found.workspace()));
		return managed.zipWhen(_ -> this.workspaces.locks(userId)).flatMap(both -> {
			Map<String, Workspace> byId = both.getT1();
			Criteria criteria = Criteria.where("workspaceId").in(byId.keySet()).and("deletedAt").isNull();
			if (type != null) {
				criteria = criteria.and("type").is(type);
			}
			if (addedBy != null) {
				criteria = criteria.and("addedBy").is(addedBy);
			}
			Map<String, Mono<String>> names = new ConcurrentHashMap<>();
			return this.mongo.find(Query.query(criteria).with(Sort.by("createdAt")), LinkedAccount.class)
				.concatMap(account -> names
					.computeIfAbsent(account.addedBy(),
							id -> this.users.findById(id).map(user -> user.displayName()).defaultIfEmpty("").cache())
					.zipWith(this.accountDevices.countByLinkedAccountId(account.id()))
					.map(found -> this.mapper.toBusiness(account, byId.get(account.workspaceId()).name(),
							found.getT1().isEmpty() ? null : found.getT1(), found.getT2(),
							both.getT2().linkedAccountIds().contains(account.id()), this.cipher)))
				.collectList();
		});
	}

	/**
	 * {@code POST /v1/business/workspaces/{id}/linked-accounts}: Owner, Admin or its MANAGERs. The
	 * type must be allowed (409 {@code /problems/type-not-allowed}), the workspace within its limit
	 * (409 {@code /problems/plan-limit}) and the identifier new in it (409
	 * {@code /problems/duplicate-identifier}; checked here, a rare race is accepted). A locked
	 * workspace is 409 {@code /problems/plan-limit-locked}.
	 */
	public Mono<BusinessLinkedAccountResponse> businessCreate(String userId, String workspaceId, BusinessLinkedAccountRequest body) {
		String id = UUID.randomUUID().toString();
		LinkedAccountRequest same = new LinkedAccountRequest(body.label(), body.type(), body.identifier(), body.domain(),
				body.color(), 0, 1L);
		return businessBudget(userId).then(this.workspaces.manageable(userId, workspaceId))
			.delayUntil(managed -> unlocked(userId, locks -> locks.workspaceIds().contains(managed.workspace().id())))
			.flatMap(managed -> {
			Workspace workspace = managed.workspace();
			String label = validLabel(id, same);
			if (!workspace.allowedTypes().contains(body.type()) || !managed.businessAllowedTypes().contains(body.type())) {
				return Mono.error(new ApiException(ErrorCode.TYPE_NOT_ALLOWED));
			}
			String identifierHash = identifierHash(body.identifier());
			return this.accounts.countByWorkspaceIdAndDeletedAtIsNull(workspace.id())
				.flatMap(count -> {
					int limit = managed.linkedAccountLimit();
					if (limit != PlanProperties.UNLIMITED && count >= limit) {
						return this.productEvents.limitHit(userId, ProductEvent.Type.PLAN_LIMIT_HIT, "WORKSPACE_LINKED_ACCOUNTS", null)
							.then(Mono.error(new ApiException(ErrorCode.PLAN_LIMIT,
								"This workspace allows " + limit + " linked account(s). Upgrade or remove one to add another.")
							.with("limit", limit)));
					}
					Instant now = this.clock.instant();
					LinkedAccount account = LinkedAccount.builder()
						.id(id)
						.businessId(workspace.businessId())
						.workspaceId(workspace.id())
						.addedBy(userId)
						.label(label)
						.type(body.type())
						.identifierEnc(encryptIdentifier(same))
						.identifierHash(identifierHash)
						.domain(body.domain())
						.color(body.color())
						.order(count.intValue())
						.version(1)
						.createdAt(now)
						.updatedAt(now)
						.build();
					return notDuplicate(workspace.id(), identifierHash, null).then(this.accounts.insert(account));
				})
				.flatMap(saved -> audit(userId, "account.add", saved, null).then(toBusinessResponse(saved, workspace)));
		});
	}

	/** {@code PATCH /v1/business/linked-accounts/{id}}: label, color, identifier (duplicates re-checked); raises the version; 409 {@code /problems/plan-limit-locked} for a locked one. */
	public Mono<BusinessLinkedAccountResponse> businessUpdate(String userId, String id, UpdateBusinessLinkedAccountRequest body) {
		return businessBudget(userId).then(businessAccount(userId, id))
			.delayUntil(found -> unlocked(userId, locks -> locks.linkedAccountIds().contains(id)))
			.flatMap(found -> {
			LinkedAccount account = found.getT1();
			Update update = new Update().set("updatedAt", this.clock.instant()).inc("version", 1);
			Mono<Void> check = Mono.empty();
			if (body.label() != null) {
				update.set("label", validLabel(account.id(),
						new LinkedAccountRequest(body.label(), account.type(), null, account.domain(), null, 0, 1L)));
			}
			if (body.color() != null) {
				update.set("color", body.color());
			}
			if (body.identifier() != null) {
				String identifier = body.identifier().trim();
				String hash = identifierHash(identifier);
				update.set("identifierEnc", identifier.isEmpty() ? null : this.cipher.encrypt(identifier)).set("identifierHash", hash);
				check = notDuplicate(account.workspaceId(), hash, account.id());
			}
			List<String> fields = new ArrayList<>();
			if (body.label() != null) {
				fields.add("label");
			}
			if (body.color() != null) {
				fields.add("color");
			}
			if (body.identifier() != null) {
				fields.add("identifier");
			}
			Query live = Query.query(Criteria.where("_id").is(id).and("deletedAt").isNull());
			return check.then(this.mongo.findAndModify(live, update, FindAndModifyOptions.options().returnNew(true), LinkedAccount.class))
				.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.LINKED_ACCOUNT_NOT_FOUND)))
				.flatMap(saved -> audit(userId, "account.update", saved, Map.of("fields", fields))
					.then(toBusinessResponse(saved, found.getT2())));
		});
	}

	/** {@code DELETE /v1/business/linked-accounts/{id}}: soft delete (tombstone, version raised), like Personal. */
	public Mono<Void> businessDelete(String userId, String id) {
		return businessBudget(userId).then(businessAccount(userId, id)).flatMap(found -> {
			Instant now = this.clock.instant();
			return this.mongo.updateFirst(Query.query(Criteria.where("_id").is(id).and("deletedAt").isNull()),
					new Update().set("deletedAt", now).set("updatedAt", now).inc("version", 1), LinkedAccount.class)
				.then(this.accountDevices.deleteByLinkedAccountId(id))
				.then(audit(userId, "account.remove", found.getT1(), null));
		}).then();
	}

	/**
	 * Test-account reset: deletes the workspace linked accounts these users added, as
	 * {@link #businessDelete} does (tombstones, so other members' devices drop them). Returns how many.
	 */
	public Mono<Long> deleteAddedBy(Collection<String> userIds) {
		Instant now = this.clock.instant();
		return this.mongo.find(Query.query(Criteria.where("addedBy").in(userIds).and("deletedAt").isNull()), LinkedAccount.class)
			.concatMap(account -> this.mongo.updateFirst(Query.query(Criteria.where("_id").is(account.id()).and("deletedAt").isNull()),
					new Update().set("deletedAt", now).set("updatedAt", now).inc("version", 1), LinkedAccount.class)
				.then(this.accountDevices.deleteByLinkedAccountId(account.id()))
				.thenReturn(account))
			.count();
	}

	/**
	 * {@code PUT/DELETE /v1/linked-accounts/{id}/device}: Dual App records whether the calling
	 * device uses this workspace linked account. The caller must be able to use it (404
	 * otherwise); 403 for Personal users; 400 from the console; 409
	 * {@code /problems/plan-limit-locked} for the PUT on a locked one. Idempotent.
	 */
	public Mono<Void> markDevice(String userId, String deviceId, String id, boolean using) {
		return this.devices.isWeb(deviceId)
			.flatMap(web -> web ? Mono.<Access>error(new ApiException(ErrorCode.BAD_REQUEST,
					"Only Dual App reports the devices using a linked account.")) : businessUser(userId))
			.flatMap(access -> this.accounts.findById(id)
				.filter(account -> account.deletedAt() == null && access.workspaces().stream()
					.anyMatch(usable -> usable.workspace().id().equals(account.workspaceId())))
				.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.LINKED_ACCOUNT_NOT_FOUND))))
			.delayUntil(_ -> using ? unlocked(userId, locks -> locks.linkedAccountIds().contains(id)) : Mono.empty())
			.flatMap(account -> using ? this.accountDevices.insert(LinkedAccountDevice.builder()
				.id(Ids.newId())
				.linkedAccountId(account.id())
				.workspaceId(account.workspaceId())
				.businessId(account.businessId())
				.userId(userId)
				.deviceId(deviceId)
				.since(this.clock.instant())
				.build()).then().onErrorResume(DuplicateKeyException.class, _ -> Mono.empty())
					: this.accountDevices.deleteByLinkedAccountIdAndDeviceId(account.id(), deviceId).then());
	}

	/** 409 {@code /problems/plan-limit-locked} when {@code locked} says so for the caller's Business. */
	private Mono<Void> unlocked(String userId, Predicate<Locks> locked) {
		return this.workspaces.locks(userId)
			.flatMap(locks -> locked.test(locks) ? Mono.error(new ApiException(ErrorCode.PLAN_LIMIT_LOCKED)) : Mono.empty());
	}

	/** An audit event about a workspace linked account: its label and type, never its identifier. */
	private Mono<Void> audit(String userId, String action, LinkedAccount account, Map<String, Object> details) {
		Map<String, Object> all = new LinkedHashMap<>(Map.of("type", account.type().name()));
		if (details != null) {
			all.putAll(details);
		}
		return this.audit.record(AuditService.Entry.builder()
			.businessId(account.businessId())
			.actorUserId(userId)
			.action(action)
			.targetType("LINKED_ACCOUNT")
			.targetId(account.id())
			.targetLabel(account.label())
			.workspaceId(account.workspaceId())
			.details(all)
			.build());
	}

	/** The workspaces a Business user can use; 403 {@code /problems/business-role-required} for Personal users. */
	private Mono<Access> businessUser(String userId) {
		return this.users.findById(userId)
			.filter(user -> user.edition() == User.Edition.BUSINESS)
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.BUSINESS_ROLE_REQUIRED)))
			.then(this.workspaces.usable(userId));
	}

	/** A live workspace linked account the caller manages; 404 for unknown, deleted or another Business's. */
	private Mono<Tuple2<LinkedAccount, Workspace>> businessAccount(String userId, String id) {
		return this.accounts.findById(id)
			.filter(account -> account.workspaceId() != null && account.deletedAt() == null)
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.LINKED_ACCOUNT_NOT_FOUND)))
			.flatMap(account -> this.workspaces.manageable(userId, account.workspaceId())
				.onErrorMap(error -> ApiException.is(error, ErrorCode.WORKSPACE_NOT_FOUND),
						_ -> new ApiException(ErrorCode.LINKED_ACCOUNT_NOT_FOUND))
				.map(managed -> Tuples.of(account, managed.workspace())));
	}

	private Mono<Void> notDuplicate(String workspaceId, String identifierHash, String exceptId) {
		if (identifierHash == null) {
			return Mono.empty();
		}
		return this.accounts.findByWorkspaceIdAndIdentifierHashAndDeletedAtIsNull(workspaceId, identifierHash)
			.filter(other -> !other.id().equals(exceptId))
			.hasElements()
			.flatMap(taken -> taken ? Mono.error(new ApiException(ErrorCode.DUPLICATE_IDENTIFIER)) : Mono.empty());
	}

	/** HMAC of the trimmed, lower-cased identifier; null when there is none. */
	private String identifierHash(String identifier) {
		return StringUtils.hasText(identifier) ? this.cipher.hmac(identifier.trim().toLowerCase(Locale.ROOT)) : null;
	}

	/** One just added or changed, so not locked. */
	private Mono<BusinessLinkedAccountResponse> toBusinessResponse(LinkedAccount account, Workspace workspace) {
		return this.users.findById(account.addedBy())
			.map(User::displayName)
			.defaultIfEmpty("")
			.zipWith(this.accountDevices.countByLinkedAccountId(account.id()))
			.map(found -> this.mapper.toBusiness(account, workspace.name(), found.getT1().isEmpty() ? null : found.getT1(),
					found.getT2(), false, this.cipher));
	}

	private Mono<Void> businessBudget(String userId) {
		SignInBudget budget = SignInBudget.LINKED_ACCOUNT_WRITE;
		return this.rateLimiter.check(budget.keyPrefix + userId, budget.perHour, SignInBudget.WINDOW);
	}

	private Mono<LinkedAccountListResponse> list(String userId, Instant since, Instant now, boolean full) {
		Flux<LinkedAccount> items = full ? this.accounts.findByUserIdAndDeletedAtIsNull(userId, Sort.by("order", "createdAt"))
				: this.accounts.findByUserIdAndUpdatedAtGreaterThanEqual(userId, since, Sort.by("updatedAt"));
		return items.map(account -> toResponse(account, null)).collectList()
			.map(list -> new LinkedAccountListResponse(list, now, full, null, null));
	}

	/**
	 * Creates (within the plan limit) or updates one item. A stale version or a deleted item
	 * returns the stored copy unchanged; another user's id is 404.
	 */
	public Mono<LinkedAccountResponse> put(String userId, String id, LinkedAccountRequest body) {
		log.info("Upserting linked account: userId={}, accountId={}, type={}", userId, id, body.type());
		return writeBudget(userId).then(Mono.fromCallable(() -> validLabel(id, body)))
			.flatMap(label -> this.accounts.findById(id)
				.flatMap(existing -> update(userId, existing, body, label))
				.switchIfEmpty(Mono.defer(() -> create(userId, id, body, label))))
			.map(account -> toResponse(account, null));
	}

	/** Marks the item deleted and raises its version; already deleted is a no-op. */
	public Mono<Void> delete(String userId, String id) {
		log.info("Deleting linked account: userId={}, accountId={}", userId, id);
		return writeBudget(userId).then(this.accounts.findById(id))
			.filter(account -> account.userId().equals(userId))
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.LINKED_ACCOUNT_NOT_FOUND)))
			.flatMap(_ -> {
				Instant now = this.clock.instant();
				return this.mongo.updateFirst(ownLive(userId, id),
						new Update().set("deletedAt", now).set("updatedAt", now).inc("version", 1), LinkedAccount.class);
			})
			.then();
	}

	/**
	 * Sets {@code order} of the user's own live items and raises the version of each one whose
	 * order changed, so devices applying only higher versions pick it up; unknown ids are ignored.
	 */
	public Mono<Void> reorder(String userId, List<LinkedAccountOrderRequest> entries) {
		return writeBudget(userId).thenMany(Flux.fromIterable(entries))
			.concatMap(entry -> this.mongo.updateFirst(
					ownLive(userId, entry.id()).addCriteria(Criteria.where("order").ne(entry.order())),
					new Update().set("order", entry.order()).set("updatedAt", this.clock.instant()).inc("version", 1),
					LinkedAccount.class))
			.then();
	}

	/** Hard-deletes all of the user's items (sync turned off in the app). */
	public Mono<Void> deleteAll(String userId) {
		return writeBudget(userId).then(this.accounts.deleteByUserId(userId)).then();
	}

	private Mono<LinkedAccount> update(String userId, LinkedAccount existing, LinkedAccountRequest body, String label) {
		if (!existing.userId().equals(userId)) {
			return Mono.error(new ApiException(ErrorCode.LINKED_ACCOUNT_NOT_FOUND));
		}
		if (existing.deletedAt() != null) {
			return Mono.just(existing);
		}
		Query newer = ownLive(userId, existing.id()).addCriteria(Criteria.where("version").lt(body.version()));
		Update update = new Update().set("label", label)
			.set("type", body.type())
			.set("identifierEnc", encryptIdentifier(body))
			.set("domain", body.domain())
			.set("color", body.color())
			.set("order", body.order())
			.set("version", body.version())
			.set("updatedAt", this.clock.instant());
		return this.mongo.findAndModify(newer, update, FindAndModifyOptions.options().returnNew(true), LinkedAccount.class)
			// Not newer (or deleted meanwhile): the app adopts the stored copy.
			.switchIfEmpty(Mono.defer(() -> this.accounts.findById(existing.id())));
	}

	private Mono<LinkedAccount> create(String userId, String id, LinkedAccountRequest body, String label) {
		Instant now = this.clock.instant();
		LinkedAccount account = LinkedAccount.builder()
			.id(id)
			.userId(userId)
			.label(label)
			.type(body.type())
			.identifierEnc(encryptIdentifier(body))
			.domain(body.domain())
			.color(body.color())
			.order(body.order())
			.version(body.version())
			.createdAt(now)
			.updatedAt(now)
			.build();
		return checkLimit(userId).then(this.accounts.insert(account))
			// The same id created concurrently (e.g. by another device): treat this one as an update.
			.onErrorResume(DuplicateKeyException.class,
					_ -> this.accounts.findById(id).flatMap(existing -> update(userId, existing, body, label)));
	}

	/** 409 {@code /problems/plan-limit} when the user already has as many live items as the plan allows. */
	private Mono<Void> checkLimit(String userId) {
		return this.users.findById(userId)
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.UNAUTHORIZED)))
			.flatMap(user -> {
				int limit = this.plans.limits(user.planCode()).maxLinkedAccounts();
				if (limit == PlanProperties.UNLIMITED) {
					return Mono.empty();
				}
				return this.accounts.countByUserIdAndDeletedAtIsNull(userId)
					.flatMap(count -> (count >= limit)
							? this.productEvents.limitHit(userId, ProductEvent.Type.PLAN_LIMIT_HIT, "LINKED_ACCOUNTS", null)
								.then(Mono.error(new ApiException(ErrorCode.PLAN_LIMIT,
									"Your plan allows " + limit + " linked account(s). Upgrade or remove one to add another.")
								.with("limit", limit)))
							: Mono.empty());
			});
	}

	/** Business users get 403 {@code /problems/personal-only}, then the write budget applies. */
	private Mono<Void> writeBudget(String userId) {
		SignInBudget budget = SignInBudget.LINKED_ACCOUNT_WRITE;
		return personalOnly(userId).then(this.rateLimiter.check(budget.keyPrefix + userId, budget.perHour, SignInBudget.WINDOW));
	}

	/** Personal linked accounts are for Personal users only (Business ones come with workspaces). */
	private Mono<Void> personalOnly(String userId) {
		return this.users.findById(userId)
			.filter(user -> user.edition() == User.Edition.BUSINESS)
			.flatMap(_ -> Mono.error(new ApiException(ErrorCode.PERSONAL_ONLY)));
	}

	private static Query ownLive(String userId, String id) {
		return Query.query(Criteria.where("_id").is(id).and("userId").is(userId).and("deletedAt").isNull());
	}

	private String encryptIdentifier(LinkedAccountRequest body) {
		return StringUtils.hasText(body.identifier()) ? this.cipher.encrypt(body.identifier().trim()) : null;
	}

	private LinkedAccountResponse toResponse(LinkedAccount account, Boolean locked) {
		return this.mapper.toResponse(account, locked, this.cipher);
	}

	/**
	 * Rules bean validation cannot express: the id is a UUID, the label is 1 to 60 characters
	 * after trimming, and {@code domain} is required for CUSTOM and refused for other types. 400
	 * with field errors, the same shape as other validation errors. Returns the trimmed label.
	 */
	private static String validLabel(String id, LinkedAccountRequest body) {
		List<Map<String, String>> errors = new ArrayList<>();
		if (!id.matches(UUID_PATTERN)) {
			errors.add(Map.of("field", "id", "message", "must be a UUID"));
		}
		String label = body.label().trim();
		if (label.isEmpty() || label.length() > MAX_LABEL) {
			errors.add(Map.of("field", "label", "message",
					label.isEmpty() ? "must not be blank" : "size must be between 1 and " + MAX_LABEL));
		}
		if (body.type() == Type.CUSTOM && body.domain() == null) {
			errors.add(Map.of("field", "domain", "message", "is required for CUSTOM"));
		}
		if (body.type() != Type.CUSTOM && body.domain() != null) {
			errors.add(Map.of("field", "domain", "message", "must be null unless type is CUSTOM"));
		}
		if (!errors.isEmpty()) {
			throw new ApiException(ErrorCode.BAD_REQUEST, "Invalid request content.").with("errors", errors);
		}
		return label;
	}

}
