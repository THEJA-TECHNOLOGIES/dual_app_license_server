package app.dual.dual_license_server.admin;

import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.admin.dto.request.AdminComplimentaryRequest;
import app.dual.dual_license_server.admin.dto.response.AdminActivityDayResponse;
import app.dual.dual_license_server.admin.dto.response.AdminDeviceResponse;
import app.dual.dual_license_server.admin.dto.response.AdminLicenseResponse;
import app.dual.dual_license_server.admin.dto.response.AdminLinkedAccountResponse;
import app.dual.dual_license_server.admin.dto.response.AdminMembershipResponse;
import app.dual.dual_license_server.admin.dto.response.AdminUserDetailResponse;
import app.dual.dual_license_server.admin.dto.response.AdminUserPageResponse;
import app.dual.dual_license_server.admin.dto.response.AdminUserResponse;
import app.dual.dual_license_server.admin.dto.response.RevealResponse;
import app.dual.dual_license_server.admin.dto.response.SearchResponse;
import app.dual.dual_license_server.admin.mapper.AdminBillingMapper;
import app.dual.dual_license_server.admin.mapper.AdminMapper;
import app.dual.dual_license_server.auth.SignInBudget;
import app.dual.dual_license_server.billing.PlanCatalog;
import app.dual.dual_license_server.billing.Subscription;
import app.dual.dual_license_server.billing.SubscriptionService;
import app.dual.dual_license_server.business.Business;
import app.dual.dual_license_server.business.BusinessMember;
import app.dual.dual_license_server.business.BusinessRepository;
import app.dual.dual_license_server.business.BusinessRole;
import app.dual.dual_license_server.business.Workspace;
import app.dual.dual_license_server.business.WorkspaceService;
import app.dual.dual_license_server.common.exception.ApiException;
import app.dual.dual_license_server.common.exception.ErrorCode;
import app.dual.dual_license_server.common.ratelimit.RateLimiter;
import app.dual.dual_license_server.common.security.DataCipher;
import app.dual.dual_license_server.device.Device;
import app.dual.dual_license_server.device.DeviceService;
import app.dual.dual_license_server.license.License;
import app.dual.dual_license_server.linkedaccount.LinkedAccount;
import app.dual.dual_license_server.linkedaccount.LinkedAccountRepository;
import app.dual.dual_license_server.auth.ConsoleTwoStepService;
import app.dual.dual_license_server.business.BusinessService;
import app.dual.dual_license_server.user.AccountDeletionService;
import app.dual.dual_license_server.user.Identity;
import app.dual.dual_license_server.user.User;
import app.dual.dual_license_server.user.UserActivityDay;
import app.dual.dual_license_server.user.UserRepository;

/**
 * Theja Admin search and user support: read views for every role; linked accounts, reveal and
 * the support actions for OWNER and SUPPORT. Every write is audited with its reason.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminUserService {

	static final int SEARCH_LIMIT = 10;

	static final int RECENT_LICENSES = 50;

	static final int ACTIVITY_DAYS = 90;

	private static final StaffRole[] ALL = StaffRole.values();

	private final StaffAccess access;

	private final StaffAuditService audit;

	private final UserRepository users;

	private final BusinessRepository businesses;

	private final LinkedAccountRepository linkedAccounts;

	private final DeviceService devices;

	private final WorkspaceService workspaces;

	private final AdminMapper mapper;

	private final DataCipher cipher;

	private final RateLimiter rateLimiter;

	private final ReactiveMongoTemplate mongo;

	private final AccountDeletionService deletion;

	private final AdminBillingMapper billingMapper;

	private final SubscriptionService subscriptions;

	private final PlanCatalog plans;

	private final Clock clock;

	/** {@code GET /admin/v1/search}: {@code q} of at least 2 characters, else 400. */
	public Mono<SearchResponse> search(StaffPrincipal principal, String q) {
		String text = (q == null) ? "" : q.trim();
		if (text.length() < 2) {
			return Mono.error(StaffAccess.badField("q", "must be at least 2 characters"));
		}
		Pattern prefix = Pattern.compile("^" + Pattern.quote(text.toLowerCase(Locale.ROOT)));
		Pattern namePrefix = Pattern.compile("^" + Pattern.quote(text), Pattern.CASE_INSENSITIVE);
		Query userQuery = Query.query(new Criteria().orOperator(Criteria.where("email").regex(prefix), Criteria.where("_id").is(text)))
			.limit(SEARCH_LIMIT);
		Query businessQuery = Query.query(new Criteria().orOperator(Criteria.where("name").regex(namePrefix),
				Criteria.where("_id").is(text))).limit(SEARCH_LIMIT);
		Query deviceQuery = Query.query(new Criteria().orOperator(Criteria.where("_id").is(text), Criteria.where("installId").is(text)))
			.limit(SEARCH_LIMIT);
		return this.access.caller(principal, ALL)
			.then(this.mongo.find(userQuery, User.class)
				.concatMap(user -> businessName(user).map(name -> this.mapper.toUserHit(user, name.orElse(null))))
				.collectList())
			.zipWhen(_ -> this.mongo.find(businessQuery, Business.class).map(this.mapper::toBusinessHit).collectList())
			.zipWhen(_ -> this.mongo.find(deviceQuery, Device.class)
				.concatMap(device -> this.users.findById(device.userId())
					.map(user -> Optional.ofNullable(user.email()))
					.defaultIfEmpty(Optional.empty())
					.map(email -> this.mapper.toDeviceHit(device, email.orElse(null))))
				.collectList())
			.map(found -> new SearchResponse(found.getT1().getT1(), found.getT1().getT2(), found.getT2()));
	}

	/** {@code GET /admin/v1/users}: newest first; {@code q} is an email prefix or a user id. */
	public Mono<AdminUserPageResponse> list(StaffPrincipal principal, String q, User.Edition edition, String plan,
			User.Status status, int page, int size) {
		List<Criteria> all = new ArrayList<>();
		if (StringUtils.hasText(q)) {
			String text = q.trim();
			all.add(new Criteria().orOperator(
					Criteria.where("email").regex(Pattern.compile("^" + Pattern.quote(text.toLowerCase(Locale.ROOT)))),
					Criteria.where("_id").is(text)));
		}
		if (edition != null) {
			all.add(Criteria.where("edition").is(edition));
		}
		if (StringUtils.hasText(plan)) {
			all.add(Criteria.where("planCode").is(plan.trim()));
		}
		if (status != null) {
			all.add(Criteria.where("status").is(status));
		}
		Query query = all.isEmpty() ? new Query() : Query.query(new Criteria().andOperator(all));
		return StaffAccess.validPage(page, size)
			.then(this.access.caller(principal, ALL))
			.then(this.mongo.find(Query.of(query).with(Sort.by(Sort.Direction.DESC, "createdAt")).skip((long) page * size).limit(size),
					User.class)
				.concatMap(this::toUser)
				.collectList())
			.zipWith(this.mongo.count(query, User.class))
			.map(found -> new AdminUserPageResponse(found.getT1(), found.getT2()));
	}

	/** {@code GET /admin/v1/users/{id}}: the list fields, sign-in providers and Business membership. */
	public Mono<AdminUserDetailResponse> detail(StaffPrincipal principal, String userId) {
		return this.access.caller(principal, ALL)
			.then(user(userId))
			.flatMap(user -> toUser(user)
				.zipWith(this.mongo.find(Query.query(Criteria.where("userId").is(userId)).with(Sort.by("createdAt")), Identity.class)
					.map(Identity::provider)
					.distinct()
					.collectList())
				.zipWhen(_ -> membership(userId).map(Optional::of).defaultIfEmpty(Optional.empty()))
				.zipWith(this.mongo.findOne(Query.query(Criteria.where("externalId").is("revenuecat:" + userId)), Subscription.class)
					.map(this.billingMapper::toStoreSubscription)
					.map(Optional::of)
					.defaultIfEmpty(Optional.empty()))
				.zipWith(this.subscriptions.findComplimentary(Subscription.OwnerType.USER, userId)
					.map(this.mapper::toComplimentary)
					.map(Optional::of)
					.defaultIfEmpty(Optional.empty()))
				.map(found -> new AdminUserDetailResponse(found.getT1().getT1().getT1().getT1(),
						found.getT1().getT1().getT1().getT2(), found.getT1().getT1().getT2().orElse(null),
						found.getT1().getT2().orElse(null), found.getT2().orElse(null))));
	}

	/** {@code POST /admin/v1/users/{id}/complimentary-subscription} (OWNER only, reason required). */
	public Mono<AdminUserDetailResponse> grantComplimentary(StaffPrincipal principal, String userId,
			AdminComplimentaryRequest request) {
		log.info("Admin granting complimentary subscription: userId={}, planCode={}, mode={}", userId,
				request.planCode(), request.mode());
		var plan = this.plans.plan(request.planCode()).orElse(null);
		if (plan == null || plan.edition() != User.Edition.PERSONAL || !plan.paid()) {
			return Mono.error(StaffAccess.badField("planCode", "must be an active paid Personal plan"));
		}
		if (request.mode() == SubscriptionService.ComplimentaryMode.FIXED
				&& (request.expiresAt() == null || !request.expiresAt().isAfter(this.clock.instant()))) {
			return Mono.error(StaffAccess.badField("expiresAt", "must be in the future for FIXED mode"));
		}
		return this.access.caller(principal, StaffRole.OWNER)
			.flatMap(caller -> user(userId).flatMap(user -> {
				if (user.edition() == User.Edition.BUSINESS) {
					return Mono.error(new ApiException(ErrorCode.PERSONAL_ONLY,
							"Business members inherit their Business plan."));
				}
				return this.subscriptions
					.grantComplimentary(Subscription.OwnerType.USER, userId, request.planCode(), request.mode(),
							request.expiresAt(), request.period(), 1)
					.flatMap(saved -> record(caller, "user.complimentary-grant", user, request.reason(),
							complimentaryDetails(saved)))
					.then(detail(principal, userId));
			}));
	}

	/** {@code DELETE /admin/v1/users/{id}/complimentary-subscription} (OWNER only, reason required). */
	public Mono<AdminUserDetailResponse> revokeComplimentary(StaffPrincipal principal, String userId, String reason) {
		return this.access.caller(principal, StaffRole.OWNER)
			.flatMap(caller -> user(userId).flatMap(user -> this.subscriptions
				.revokeComplimentary(Subscription.OwnerType.USER, userId)
				.then(record(caller, "user.complimentary-revoke", user, reason, Map.of()))
				.then(detail(principal, userId))));
	}

	private static Map<String, Object> complimentaryDetails(Subscription sub) {
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("planCode", sub.planCode());
		details.put("lifetime", sub.lifetime());
		if (sub.period() != null) {
			details.put("period", sub.period().name());
		}
		if (sub.currentPeriodEnd() != null) {
			details.put("currentPeriodEnd", sub.currentPeriodEnd().toString());
		}
		return details;
	}

	/** {@code GET /admin/v1/users/{id}/devices}: every device, newest first, including signed-out ones. */
	public Mono<List<AdminDeviceResponse>> devices(StaffPrincipal principal, String userId) {
		return this.access.caller(principal, ALL)
			.then(user(userId))
			.flatMap(_ -> this.mongo.find(Query.query(Criteria.where("userId").is(userId)).with(Sort.by(Sort.Direction.DESC, "createdAt")),
					Device.class).map(this.mapper::toDevice).collectList());
	}

	/**
	 * {@code GET /admin/v1/users/{id}/linked-accounts} (OWNER, SUPPORT): the user's own linked
	 * accounts and, for a Business member, those of the workspaces they can use; deleted ones
	 * (kept 90 days) included. Identifiers masked.
	 */
	public Mono<List<AdminLinkedAccountResponse>> linkedAccounts(StaffPrincipal principal, String userId) {
		return this.access.caller(principal, StaffRole.OWNER, StaffRole.SUPPORT)
			.then(user(userId))
			.flatMap(user -> {
				Mono<Map<String, Workspace>> usable = this.workspaces.usable(userId)
					.map(found -> {
						Map<String, Workspace> byId = new LinkedHashMap<>();
						found.workspaces().forEach(w -> byId.put(w.workspace().id(), w.workspace()));
						return byId;
					})
					.defaultIfEmpty(Map.of());
				return usable.zipWhen(_ -> businessName(user)).flatMap(found -> {
					Map<String, Workspace> byId = found.getT1();
					Criteria own = Criteria.where("userId").is(userId);
					Criteria criteria = byId.isEmpty() ? own
							: new Criteria().orOperator(own, Criteria.where("workspaceId").in(byId.keySet()));
					return this.mongo.find(Query.query(criteria).with(Sort.by("createdAt")), LinkedAccount.class)
						.map(account -> {
							Workspace workspace = (account.workspaceId() == null) ? null : byId.get(account.workspaceId());
							return this.mapper.toLinkedAccount(account, IdentifierMask.mask(this.cipher.decrypt(account.identifierEnc())),
									(workspace == null) ? null : workspace.name(),
									(account.businessId() == null) ? null : found.getT2().orElse(null));
						})
						.collectList();
				});
			});
	}

	/**
	 * {@code POST /admin/v1/linked-accounts/{id}/reveal} (OWNER, SUPPORT, step-up): the full
	 * identifier, once; 20 per hour per staff member; audited {@code identifier.reveal} with the
	 * label, never the identifier.
	 */
	public Mono<RevealResponse> reveal(StaffPrincipal principal, String id, String reason, String totpCode) {
		SignInBudget budget = SignInBudget.ADMIN_REVEAL;
		return this.access.caller(principal, StaffRole.OWNER, StaffRole.SUPPORT)
			.flatMap(caller -> this.rateLimiter.check(budget.keyPrefix + caller.id(), budget.perHour, SignInBudget.WINDOW)
				.then(this.linkedAccounts.findById(id))
				.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.LINKED_ACCOUNT_NOT_FOUND, "No such linked account.")))
				.flatMap(account -> this.access.stepUp(caller, totpCode)
					.flatMap(actor -> this.audit.record(actor, StaffAuditService.Entry.builder()
						.action("identifier.reveal")
						.targetType("linked-account")
						.targetId(account.id())
						.targetLabel(account.label())
						.businessId(account.businessId())
						.reason(reason)
						.details(Map.of("type", account.type().name()))
						.build()))
					.thenReturn(new RevealResponse(this.cipher.decrypt(account.identifierEnc())))));
	}

	/** {@code GET /admin/v1/users/{id}/licenses}: the 50 most recent licenses. */
	public Mono<List<AdminLicenseResponse>> licenses(StaffPrincipal principal, String userId) {
		return this.access.caller(principal, ALL)
			.then(user(userId))
			.flatMap(_ -> this.mongo.find(Query.query(Criteria.where("userId").is(userId))
				.with(Sort.by(Sort.Direction.DESC, "issuedAt"))
				.limit(RECENT_LICENSES), License.class).map(this.mapper::toLicense).collectList());
	}

	/** {@code GET /admin/v1/users/{id}/activity}: the last 90 activity days, newest first. */
	public Mono<List<AdminActivityDayResponse>> activity(StaffPrincipal principal, String userId) {
		return this.access.caller(principal, ALL)
			.then(user(userId))
			.flatMap(_ -> this.mongo.find(Query.query(Criteria.where("userId").is(userId))
				.with(Sort.by(Sort.Direction.DESC, "day"))
				.limit(ACTIVITY_DAYS), UserActivityDay.class).map(this.mapper::toActivityDay).collectList());
	}

	/**
	 * {@code POST /admin/v1/users/{id}/disable} (OWNER, SUPPORT): status DISABLED and every device
	 * revoked; a Business Owner is 409 {@code /problems/owner-change-not-allowed} (transfer first).
	 */
	public Mono<AdminUserResponse> disable(StaffPrincipal principal, String userId, String reason) {
		return this.access.caller(principal, StaffRole.OWNER, StaffRole.SUPPORT)
			.flatMap(caller -> user(userId)
				.flatMap(user -> membership(userId)
					.filter(member -> member.businessRole() == BusinessRole.OWNER)
					.flatMap(_ -> Mono.<User>error(new ApiException(ErrorCode.OWNER_CHANGE_NOT_ALLOWED)))
					.switchIfEmpty(Mono.just(user)))
				.flatMap(user -> this.users.save(user.withStatus(User.Status.DISABLED)))
				.flatMap(user -> this.devices.revokeAll(userId, Device.RevokedReason.SUSPENDED)
					.then(record(caller, "user.disable", user, reason, Map.of("status", "DISABLED")))
					.then(toUser(user))));
	}

	/** {@code POST /admin/v1/users/{id}/enable} (OWNER, SUPPORT): status ACTIVE. */
	public Mono<AdminUserResponse> enable(StaffPrincipal principal, String userId, String reason) {
		return this.access.caller(principal, StaffRole.OWNER, StaffRole.SUPPORT)
			.flatMap(caller -> user(userId)
				.flatMap(user -> this.users.save(user.withStatus(User.Status.ACTIVE)))
				.flatMap(user -> record(caller, "user.enable", user, reason, Map.of("status", "ACTIVE")).then(toUser(user))));
	}

	/** {@code POST /admin/v1/users/{id}/sign-out-all} (OWNER, SUPPORT): revokes app devices; console (WEB) sessions stay. */
	public Mono<Void> signOutAll(StaffPrincipal principal, String userId, String reason) {
		return this.access.caller(principal, StaffRole.OWNER, StaffRole.SUPPORT)
			.flatMap(caller -> user(userId)
				.flatMap(user -> this.devices.revokeAppDevices(userId).then(record(caller, "user.sign-out-all", user, reason, null))));
	}

	/** {@code POST /admin/v1/users/{id}/console-2fa/reset} (OWNER, SUPPORT): removes console 2-step; audited. */
	public Mono<Void> resetConsoleTwoStep(StaffPrincipal principal, String userId, String reason) {
		return this.access.caller(principal, StaffRole.OWNER, StaffRole.SUPPORT)
			.flatMap(caller -> user(userId)
				.flatMap(user -> this.mongo.save(ConsoleTwoStepService.clear(user))
					.then(record(caller, "user.console-2fa-reset", user, reason, null))));
	}

	/** {@code DELETE /admin/v1/users/{id}/devices/{deviceId}} (OWNER, SUPPORT): revokes one active device; else 404. */
	public Mono<Void> removeDevice(StaffPrincipal principal, String userId, String deviceId, String reason) {
		return this.access.caller(principal, StaffRole.OWNER, StaffRole.SUPPORT)
			.flatMap(caller -> user(userId)
				.flatMap(user -> this.mongo.findById(deviceId, Device.class)
					.filter(device -> device.userId().equals(userId))
					.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.DEVICE_NOT_FOUND, "No such device on this account.")))
					.flatMap(device -> this.devices.remove(userId, deviceId, Device.RevokedReason.REMOVED)
						.onErrorMap(error -> ApiException.is(error, ErrorCode.DEVICE_NOT_FOUND),
								_ -> new ApiException(ErrorCode.DEVICE_NOT_FOUND, "No such device on this account."))
						.then(record(caller, "user.device-remove", user, reason, Map.of("device", deviceLabel(device)))))));
	}

	/**
	 * {@code DELETE /admin/v1/users/{id}} (OWNER, step-up): the same deletion as the user's own
	 * (a Business Owner is 409 {@code /problems/owner-must-transfer}). Audited {@code user.delete}
	 * with the email masked; a deleted user is 404.
	 */
	public Mono<Void> delete(StaffPrincipal principal, String userId, String reason, String totpCode) {
		return this.access.caller(principal, StaffRole.OWNER)
			.flatMap(caller -> user(userId)
				.filter(user -> user.status() != User.Status.DELETED)
				.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.USER_NOT_FOUND)))
				.flatMap(user -> this.deletion.ownerCheck(user)
					.then(this.access.stepUp(caller, totpCode))
					.flatMap(actor -> this.deletion.delete(user)
						.then(this.audit.record(actor, StaffAuditService.Entry.builder()
							.action("user.delete")
							.targetType("user")
							.targetId(user.id())
							.targetLabel((user.email() == null) ? null : BusinessService.mask(user.email()))
							.businessId(user.businessId())
							.reason(reason)
							.build())))));
	}

	private Mono<User> user(String userId) {
		return this.users.findById(userId).switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.USER_NOT_FOUND)));
	}

	private Mono<AdminUserResponse> toUser(User user) {
		return businessName(user)
			.zipWhen(_ -> this.devices.countAppDevices(user.id()))
			.zipWhen(_ -> this.linkedAccounts.countByUserIdAndDeletedAtIsNull(user.id()))
			.map(found -> this.mapper.toUser(user, found.getT1().getT1().orElse(null), found.getT1().getT2(), found.getT2()));
	}

	private Mono<Optional<String>> businessName(User user) {
		return (user.businessId() == null) ? Mono.just(Optional.empty())
				: this.businesses.findById(user.businessId())
					.map(b -> Optional.of(b.name()))
					.defaultIfEmpty(Optional.empty());
	}

	private Mono<AdminMembershipResponse> membership(String userId) {
		return this.mongo.findOne(Query.query(Criteria.where("userId").is(userId)), BusinessMember.class)
			.flatMap(member -> this.businesses.findById(member.businessId())
				.map(b -> new AdminMembershipResponse(b.id(), b.name(), member.businessRole(), member.status())));
	}

	private Mono<Void> record(Staff caller, String action, User user, String reason, Map<String, Object> details) {
		return this.audit.record(caller, StaffAuditService.Entry.builder()
			.action(action)
			.targetType("user")
			.targetId(user.id())
			.targetLabel(StringUtils.hasText(user.displayName()) ? user.displayName() : user.email())
			.businessId(user.businessId())
			.reason(reason)
			.details(details)
			.build());
	}

	private static String deviceLabel(Device device) {
		return StringUtils.hasText(device.model()) ? device.platform().name() + " · " + device.model() : device.platform().name();
	}

}
