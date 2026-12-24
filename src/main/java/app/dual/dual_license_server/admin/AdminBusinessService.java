package app.dual.dual_license_server.admin;

import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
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
import app.dual.dual_license_server.admin.dto.request.AdminLimitsRequest;
import app.dual.dual_license_server.admin.dto.request.AdminOnboardBusinessRequest;
import app.dual.dual_license_server.admin.dto.request.AdminPlanRequest;
import app.dual.dual_license_server.admin.dto.request.AdminResendOwnerInviteRequest;
import app.dual.dual_license_server.admin.dto.request.AdminUpdateBusinessRequest;
import app.dual.dual_license_server.admin.dto.response.AdminAuditPageResponse;
import app.dual.dual_license_server.admin.dto.response.AdminBusinessDetailResponse;
import app.dual.dual_license_server.admin.dto.response.AdminBusinessPageResponse;
import app.dual.dual_license_server.admin.dto.response.AdminBusinessResponse;
import app.dual.dual_license_server.admin.dto.response.AdminLinkedAccountResponse;
import app.dual.dual_license_server.admin.dto.response.AdminOnboardBusinessResponse;
import app.dual.dual_license_server.admin.dto.response.AdminWorkspaceResponse;
import app.dual.dual_license_server.admin.mapper.AdminMapper;
import app.dual.dual_license_server.auth.EmailCodeService;
import app.dual.dual_license_server.billing.PlanCatalog;
import app.dual.dual_license_server.billing.Subscription;
import app.dual.dual_license_server.billing.SubscriptionService;
import app.dual.dual_license_server.business.AuditEvent;
import app.dual.dual_license_server.business.Business;
import app.dual.dual_license_server.business.BusinessInvite;
import app.dual.dual_license_server.business.BusinessMember;
import app.dual.dual_license_server.business.BusinessRepository;
import app.dual.dual_license_server.business.BusinessRole;
import app.dual.dual_license_server.business.BusinessService;
import app.dual.dual_license_server.business.Workspace;
import app.dual.dual_license_server.business.dto.response.MembersResponse;
import app.dual.dual_license_server.business.dto.response.SeatsResponse;
import app.dual.dual_license_server.business.mapper.BusinessMapper;
import app.dual.dual_license_server.common.exception.ApiException;
import app.dual.dual_license_server.common.exception.ErrorCode;
import app.dual.dual_license_server.common.security.DataCipher;
import app.dual.dual_license_server.linkedaccount.LinkedAccount;
import app.dual.dual_license_server.user.User;
import app.dual.dual_license_server.user.UserRepository;

/**
 * Theja Admin Businesses: reads for every role (audit not for VIEWER; workspace linked accounts
 * only for OWNER and SUPPORT); onboarding, profile, status and Owner actions for OWNER and SUPPORT
 * ("ops"); plan, seats and limits for OWNER and FINANCE ("money"). Every write is audited with its
 * reason and the Business id.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminBusinessService {

	private static final StaffRole[] ALL = StaffRole.values();

	private static final StaffRole[] OPS = { StaffRole.OWNER, StaffRole.SUPPORT };

	private static final StaffRole[] MONEY = { StaffRole.OWNER, StaffRole.FINANCE };

	private final StaffAccess access;

	private final StaffAuditService audit;

	private final BusinessService business;

	private final BusinessRepository businesses;

	private final UserRepository users;

	private final BusinessMapper businessMapper;

	private final AdminMapper mapper;

	private final PlanCatalog plans;

	private final DataCipher cipher;

	private final ReactiveMongoTemplate mongo;

	private final Clock clock;

	private final SubscriptionService subscriptions;

	/** {@code GET /admin/v1/businesses}: newest first; {@code q} is a name prefix or a Business id. */
	public Mono<AdminBusinessPageResponse> list(StaffPrincipal principal, String q, String plan, Business.Status status,
			Boolean deletionRequested, int page, int size) {
		List<Criteria> all = new ArrayList<>();
		if (StringUtils.hasText(q)) {
			String text = q.trim();
			all.add(new Criteria().orOperator(
					Criteria.where("name").regex(Pattern.compile("^" + Pattern.quote(text), Pattern.CASE_INSENSITIVE)),
					Criteria.where("_id").is(text)));
		}
		if (StringUtils.hasText(plan)) {
			all.add(Criteria.where("planCode").is(plan.trim()));
		}
		if (status != null) {
			all.add(Criteria.where("status").is(status));
		}
		if (Boolean.TRUE.equals(deletionRequested)) {
			all.add(Criteria.where("deletionRequestedAt").ne(null));
		}
		Query query = all.isEmpty() ? new Query() : Query.query(new Criteria().andOperator(all));
		return StaffAccess.validPage(page, size)
			.then(this.access.caller(principal, ALL))
			.then(this.mongo.find(Query.of(query).with(Sort.by(Sort.Direction.DESC, "createdAt")).skip((long) page * size).limit(size),
					Business.class)
				.concatMap(this::toRow)
				.collectList())
			.zipWith(this.mongo.count(query, Business.class))
			.map(found -> new AdminBusinessPageResponse(found.getT1(), found.getT2()));
	}

	/**
	 * {@code POST /admin/v1/businesses} (ops): like the dev onboarding, but an email with a Personal
	 * account is 409 {@code /problems/email-is-personal} and the invite token is never returned.
	 */
	public Mono<AdminOnboardBusinessResponse> onboard(StaffPrincipal principal, AdminOnboardBusinessRequest request) {
		return this.access.caller(principal, OPS)
			.flatMap(caller -> ownerEmailFree(request.ownerEmail()).thenReturn(caller))
			.flatMap(caller -> this.business.onboard(this.mapper.toOnboard(request))
				.flatMap(created -> record(caller, "business.onboard", created.businessId(), request.name().trim(), request.reason(),
						Map.of("planCode", request.planCode(), "seats", (request.seats() == null) ? 0 : request.seats()))
					.thenReturn(new AdminOnboardBusinessResponse(created.businessId(), created.expiresAt()))));
	}

	/** {@code GET /admin/v1/businesses/{id}}: every role; the contact phone masked. */
	public Mono<AdminBusinessDetailResponse> detail(StaffPrincipal principal, String id) {
		return this.access.caller(principal, ALL).then(find(id)).flatMap(this::toDetail);
	}

	/**
	 * {@code PATCH /admin/v1/businesses/{id}} (ops): company fields, null fields unchanged. Audited
	 * {@code business.update} with the fields and, except billing email and contact phone, their
	 * values before and after.
	 */
	public Mono<AdminBusinessDetailResponse> update(StaffPrincipal principal, String id, AdminUpdateBusinessRequest request) {
		return this.access.caller(principal, OPS)
			.flatMap(caller -> liveBusiness(id).flatMap(before -> {
				var update = this.mapper.toUpdate(request);
				Business after = this.business.apply(before, update).withUpdatedAt(this.clock.instant());
				List<String> fields = BusinessService.changedFields(update);
				Map<String, Object> details = new LinkedHashMap<>();
				details.put("fields", fields);
				details.put("before", visible(before, fields));
				details.put("after", visible(after, fields));
				return this.businesses.save(after)
					.flatMap(saved -> record(caller, "business.update", saved.id(), saved.name(), request.reason(), details)
						.then(toDetail(saved)));
			}));
	}

	/** {@code GET /admin/v1/businesses/{id}/members}: every role; as the console lists them (invites included). */
	public Mono<MembersResponse> members(StaffPrincipal principal, String id) {
		return this.access.caller(principal, ALL).then(find(id)).flatMap(b -> this.business.members(b.id(), false));
	}

	/**
	 * {@code GET /admin/v1/businesses/{id}/workspaces}: every role, archived ones included; their
	 * linked accounts (identifiers masked, deleted ones included) only for OWNER and SUPPORT.
	 */
	public Mono<List<AdminWorkspaceResponse>> workspaces(StaffPrincipal principal, String id) {
		return this.access.caller(principal, ALL).flatMap(caller -> find(id).flatMap(b -> {
			boolean accounts = caller.role() == StaffRole.OWNER || caller.role() == StaffRole.SUPPORT;
			return this.mongo.find(Query.query(Criteria.where("businessId").is(b.id())).with(Sort.by("createdAt")), Workspace.class)
				.concatMap(w -> this.mongo.count(Query.query(Criteria.where("workspaceId").is(w.id()).and("deletedAt").isNull()),
						LinkedAccount.class)
					.zipWhen(_ -> !accounts ? Mono.just(Optional.<List<AdminLinkedAccountResponse>>empty())
							: this.mongo.find(Query.query(Criteria.where("workspaceId").is(w.id())).with(Sort.by("createdAt")), LinkedAccount.class)
								.map(account -> this.mapper.toLinkedAccount(account,
										IdentifierMask.mask(this.cipher.decrypt(account.identifierEnc())), w.name(), b.name()))
								.collectList()
								.map(Optional::of))
					.map(found -> this.mapper.toWorkspace(w, found.getT1(), found.getT2().orElse(null))))
				.collectList();
		}));
	}

	/** {@code GET /admin/v1/businesses/{id}/audit}: OWNER, SUPPORT, FINANCE; Business and Theja events, newest first. */
	public Mono<AdminAuditPageResponse> audit(StaffPrincipal principal, String id, int page, int size) {
		Query query = Query.query(Criteria.where("businessId").is(id));
		return StaffAccess.validPage(page, size)
			.then(this.access.caller(principal, StaffRole.OWNER, StaffRole.SUPPORT, StaffRole.FINANCE))
			.then(find(id))
			.then(this.mongo.find(Query.of(query).with(Sort.by(Sort.Direction.DESC, "createdAt")).skip((long) page * size).limit(size),
					AuditEvent.class).map(this.mapper::toAuditEvent).collectList())
			.zipWith(this.mongo.count(query, AuditEvent.class))
			.map(found -> new AdminAuditPageResponse(found.getT1(), found.getT2()));
	}

	/**
	 * {@code PUT /admin/v1/businesses/{id}/plan} (money): {@code seats} at least the seats in use
	 * (else 409 {@code /problems/not-enough-seats}); the Business and every member's plan change in
	 * one transaction (their access time stays, so sync is not reset).
	 */
	public Mono<AdminBusinessDetailResponse> changePlan(StaffPrincipal principal, String id, AdminPlanRequest request) {
		return this.access.caller(principal, MONEY).flatMap(caller -> {
			var plan = this.plans.plan(request.planCode()).orElse(null);
			if (plan == null || plan.edition() != User.Edition.BUSINESS) {
				return Mono.error(StaffAccess.badField("planCode", "must be a Business plan"));
			}
			return liveBusiness(id).flatMap(before -> this.business
			.seats(before, this.clock.instant())
			.flatMap(seats -> {
				int inUse = seats.used() + seats.invited();
				if (request.seats() < inUse) {
					return Mono.error(new ApiException(ErrorCode.NOT_ENOUGH_SEATS, "Fewer seats than are in use.")
						.with("inUse", inUse)
						.with("requested", request.seats()));
				}
				Map<String, Object> details = new LinkedHashMap<>();
				details.put("before", Map.of("planCode", before.planCode(), "seats", before.seats()));
				details.put("after", Map.of("planCode", request.planCode(), "seats", request.seats()));
				return this.business.applyPlan(before, request.planCode(), request.seats())
					.flatMap(saved -> record(caller, "business.plan-change", saved.id(), saved.name(), request.reason(), details)
						.then(toDetail(saved)));
			}));
		});
	}

	/**
	 * {@code PUT /admin/v1/businesses/{id}/limits} (money): the overrides as given (null clears, -1
	 * unlimited). Nothing is deleted when a limit goes down; it only refuses new workspaces and
	 * linked accounts.
	 */
	/** {@code POST /admin/v1/businesses/{id}/complimentary-subscription} (OWNER only, reason required). */
	public Mono<AdminBusinessDetailResponse> grantComplimentary(StaffPrincipal principal, String id,
			AdminComplimentaryRequest request) {
		log.info("Admin granting business complimentary subscription: businessId={}, planCode={}, mode={}", id,
				request.planCode(), request.mode());
		var plan = this.plans.plan(request.planCode()).orElse(null);
		if (plan == null || plan.edition() != User.Edition.BUSINESS || !plan.paid()) {
			return Mono.error(StaffAccess.badField("planCode", "must be an active paid Business plan"));
		}
		if (request.mode() == SubscriptionService.ComplimentaryMode.FIXED
				&& (request.expiresAt() == null || !request.expiresAt().isAfter(this.clock.instant()))) {
			return Mono.error(StaffAccess.badField("expiresAt", "must be in the future for FIXED mode"));
		}
		return this.access.caller(principal, StaffRole.OWNER).flatMap(caller -> liveBusiness(id).flatMap(before -> this.business
			.seats(before, this.clock.instant())
			.flatMap(seats -> {
				int targetSeats = (request.seats() != null) ? request.seats() : before.seats();
				int inUse = seats.used() + seats.invited();
				if (targetSeats < inUse) {
					return Mono.error(new ApiException(ErrorCode.NOT_ENOUGH_SEATS, "Fewer seats than are in use.")
						.with("inUse", inUse)
						.with("requested", targetSeats));
				}
				return this.subscriptions
					.grantComplimentary(Subscription.OwnerType.BUSINESS, id, request.planCode(), request.mode(),
							request.expiresAt(), request.period(), targetSeats)
					.flatMap(saved -> record(caller, "business.complimentary-grant", before.id(), before.name(),
							request.reason(), complimentaryDetails(saved)))
					.then(liveBusiness(id))
					.flatMap(this::toDetail);
			})));
	}

	/** {@code DELETE /admin/v1/businesses/{id}/complimentary-subscription} (OWNER only, reason required). */
	public Mono<AdminBusinessDetailResponse> revokeComplimentary(StaffPrincipal principal, String id, String reason) {
		return this.access.caller(principal, StaffRole.OWNER).flatMap(caller -> liveBusiness(id).flatMap(before -> this.subscriptions
			.revokeComplimentary(Subscription.OwnerType.BUSINESS, id)
			.then(record(caller, "business.complimentary-revoke", before.id(), before.name(), reason, Map.of()))
			.then(liveBusiness(id))
			.flatMap(this::toDetail)));
	}

	private static Map<String, Object> complimentaryDetails(Subscription sub) {
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("planCode", sub.planCode());
		details.put("seats", sub.seats());
		details.put("lifetime", sub.lifetime());
		if (sub.period() != null) {
			details.put("period", sub.period().name());
		}
		if (sub.currentPeriodEnd() != null) {
			details.put("currentPeriodEnd", sub.currentPeriodEnd().toString());
		}
		return details;
	}

	public Mono<AdminBusinessDetailResponse> changeLimits(StaffPrincipal principal, String id, AdminLimitsRequest request) {
		return this.access.caller(principal, MONEY).flatMap(caller -> liveBusiness(id).flatMap(before -> {
			Business.LimitOverrides overrides = (request.maxWorkspaces() == null && request.maxLinkedAccountsPerWorkspace() == null) ? null
					: new Business.LimitOverrides(request.maxWorkspaces(), request.maxLinkedAccountsPerWorkspace());
			Map<String, Object> details = new LinkedHashMap<>();
			details.put("before", overrides(before.limitOverrides()));
			details.put("after", overrides(overrides));
			return this.businesses.save(before.withLimitOverrides(overrides).withUpdatedAt(this.clock.instant()))
				.flatMap(saved -> record(caller, "business.limits-change", saved.id(), saved.name(), request.reason(), details)
					.then(toDetail(saved)));
		}));
	}

	/**
	 * {@code DELETE /admin/v1/businesses/{id}}: staff OWNER with step-up; {@code confirmName} must be
	 * the Business name (else 400). Removes members, invites and workspaces and keeps the Business as a
	 * DELETED tombstone (see {@link BusinessService#deleteBusiness}). Audited {@code business.delete}.
	 * A failure part-way leaves the Business not DELETED, so calling again finishes the job.
	 */
	public Mono<Void> delete(StaffPrincipal principal, String id, String reason, String totpCode, String confirmName) {
		return this.access.caller(principal, StaffRole.OWNER)
			.flatMap(caller -> liveBusiness(id)
				.flatMap(b -> b.name().equals(confirmName) ? Mono.just(b)
						: Mono.<Business>error(StaffAccess.badField("confirmName", "must be the Business name")))
				.flatMap(b -> this.access.stepUp(caller, totpCode)
					// Stop Razorpay charging at once; never fails (a failed cancel is retried hourly).
					.flatMap(actor -> this.subscriptions.cancelForDeletion(Subscription.OwnerType.BUSINESS, b.id())
						.then(this.business.deleteBusiness(b))
						.flatMap(deleted -> record(actor, "business.delete", deleted.id(), deleted.name(), reason,
								Map.of("status", "DELETED"))))));
	}

	/**
	 * {@code POST /admin/v1/businesses/{id}/suspend} (ops): SUSPENDED with the reason; sign-in,
	 * refresh and the token check then refuse its members. Devices are not revoked or wiped.
	 */
	public Mono<AdminBusinessDetailResponse> suspend(StaffPrincipal principal, String id, String reason) {
		return this.access.caller(principal, OPS)
			.flatMap(caller -> liveBusiness(id)
				.flatMap(b -> this.businesses.save(b.withStatus(Business.Status.SUSPENDED).withSuspendedReason(reason.trim())
					.withUpdatedAt(this.clock.instant())))
				.flatMap(saved -> record(caller, "business.suspend", saved.id(), saved.name(), reason, Map.of("status", "SUSPENDED"))
					.then(toDetail(saved))));
	}

	/** {@code POST /admin/v1/businesses/{id}/resume} (ops): back to ACTIVE. */
	public Mono<AdminBusinessDetailResponse> resume(StaffPrincipal principal, String id, String reason) {
		return this.access.caller(principal, OPS)
			.flatMap(caller -> liveBusiness(id)
				.flatMap(b -> this.businesses.save(b.withStatus(Business.Status.ACTIVE).withSuspendedReason(null)
					.withUpdatedAt(this.clock.instant())))
				.flatMap(saved -> record(caller, "business.resume", saved.id(), saved.name(), reason, Map.of("status", "ACTIVE"))
					.then(toDetail(saved))));
	}

	/**
	 * {@code POST /admin/v1/businesses/{id}/transfer-owner} (ops): the console's rules (ACTIVE Admin
	 * or Billing target); 409 {@code /problems/owner-not-joined} while no member is OWNER, since the
	 * pending Owner invite could still be used (resend it to a new email instead).
	 */
	public Mono<AdminBusinessDetailResponse> transferOwner(StaffPrincipal principal, String id, String targetUserId, String reason) {
		Query owner = Query.query(Criteria.where("businessId").is(id).and("businessRole").is(BusinessRole.OWNER));
		return this.access.caller(principal, OPS)
			.flatMap(caller -> liveBusiness(id)
				.flatMap(b -> this.mongo.exists(owner, BusinessMember.class)
					.flatMap(joined -> joined ? Mono.just(b) : Mono.error(new ApiException(ErrorCode.OWNER_NOT_JOINED))))
				.flatMap(b -> this.business.transferOwner(b, targetUserId)
					.then(this.users.findById(targetUserId).mapNotNull(User::displayName).defaultIfEmpty(""))
					.flatMap(name -> record(caller, "owner.transfer", b.id(), b.name(), reason,
							Map.of("toUserId", targetUserId, "toName", name))))
				.then(find(id))
				.flatMap(this::toDetail));
	}

	/**
	 * {@code POST /admin/v1/businesses/{id}/resend-owner-invite} (ops): only before the Owner joins
	 * (else 409 {@code /problems/owner-already-joined}). With {@code ownerEmail} (checked like
	 * onboarding), or when no Owner invite is left, a new invite for that email replaces the pending
	 * one; otherwise the pending one gets a new link for 7 more days. Audited with both emails masked.
	 */
	public Mono<AdminOnboardBusinessResponse> resendOwnerInvite(StaffPrincipal principal, String id, AdminResendOwnerInviteRequest request) {
		String ownerEmail = StringUtils.hasText(request.ownerEmail()) ? request.ownerEmail() : null;
		String ownerName = StringUtils.hasText(request.ownerName()) ? request.ownerName().trim() : null;
		return this.access.caller(principal, OPS)
			.flatMap(caller -> liveBusiness(id)
				.flatMap(b -> ((b.ownerUserId() != null || ownerEmail == null) ? Mono.<Void>empty() : ownerEmailFree(ownerEmail))
					.then(this.business.resendOwnerInvite(b, ownerEmail, ownerName))
					.flatMap(resent -> {
						Map<String, Object> details = new LinkedHashMap<>();
						details.put("oldEmail", resent.oldEmailMasked());
						details.put("newEmail", resent.newEmailMasked());
						return record(caller, "owner.invite-resend", b.id(), b.name(), request.reason(), details)
							.thenReturn(new AdminOnboardBusinessResponse(b.id(), resent.expiresAt()));
					})));
	}

	/** 409 {@code /problems/email-is-personal} or {@code /problems/email-in-use} when the email already has an account. */
	private Mono<Void> ownerEmailFree(String email) {
		return this.users.findByEmail(EmailCodeService.normalize(email))
			.flatMap(user -> Mono.<Void>error(new ApiException(
					(user.edition() == User.Edition.BUSINESS) ? ErrorCode.EMAIL_IN_USE : ErrorCode.EMAIL_IS_PERSONAL)));
	}

	/** The Business, else 404 {@code /problems/business-not-found}. */
	Mono<Business> find(String id) {
		return this.businesses.findById(id).switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.BUSINESS_NOT_FOUND)));
	}

	/** The Business for a change, else 404 {@code /problems/business-not-found}; a DELETED one is read-only. */
	Mono<Business> liveBusiness(String id) {
		return find(id).filter(b -> b.status() != Business.Status.DELETED)
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.BUSINESS_NOT_FOUND)));
	}

	private Mono<AdminBusinessResponse> toRow(Business b) {
		return owner(b)
			.zipWhen(_ -> this.business.seats(b, this.clock.instant()))
			.zipWhen(_ -> this.mongo.count(liveWorkspaces(b), Workspace.class))
			.zipWhen(_ -> this.mongo.count(liveAccounts(b), LinkedAccount.class))
			.map(found -> {
				AdminBusinessDetailResponse.Owner owner = found.getT1().getT1().getT1();
				String email = owner.joined() ? owner.email() : owner.inviteEmailMasked();
				return this.mapper.toBusiness(b, email, owner.joined(), found.getT1().getT1().getT2(), found.getT1().getT2(),
						found.getT2());
			});
	}

	private Mono<AdminBusinessDetailResponse> toDetail(Business b) {
		Mono<Long> members = this.mongo.count(Query.query(Criteria.where("businessId").is(b.id())), BusinessMember.class);
		Mono<Long> pendingInvites = this.mongo.count(Query.query(Criteria.where("businessId").is(b.id()).and("usedAt").isNull()
			.and("expiresAt").gt(this.clock.instant())), BusinessInvite.class);
		return owner(b)
			.zipWhen(_ -> this.business.seats(b, this.clock.instant()))
			.zipWhen(_ -> members)
			.zipWhen(_ -> pendingInvites)
			.zipWhen(_ -> this.mongo.count(liveWorkspaces(b), Workspace.class))
			.zipWhen(_ -> this.mongo.count(liveAccounts(b), LinkedAccount.class))
			.zipWhen(_ -> this.subscriptions.findComplimentary(Subscription.OwnerType.BUSINESS, b.id())
				.map(this.mapper::toComplimentary)
				.map(Optional::of)
				.defaultIfEmpty(Optional.empty()))
			.map(found -> {
				var t = found.getT1().getT1().getT1().getT1();
				AdminBusinessDetailResponse.Owner owner = t.getT1().getT1();
				SeatsResponse seats = t.getT1().getT2();
				var counts = new AdminBusinessDetailResponse.Counts(t.getT2(), found.getT1().getT1().getT1().getT2(),
						found.getT1().getT1().getT2(), found.getT1().getT2());
				var limits = new AdminBusinessDetailResponse.Limits(this.businessMapper.toLimits(this.plans.limits(b.planCode())),
						b.limitOverrides(), this.business.limits(b));
				String phone = (b.contactPhoneEnc() == null) ? null : IdentifierMask.mask(this.cipher.decrypt(b.contactPhoneEnc()));
				return this.mapper.toBusinessDetail(b, phone, owner, seats, limits, this.businessMapper.toPolicy(b.policyOrDefault()),
						counts, found.getT2().orElse(null));
			});
	}

	/** The joined Owner, or the latest pending Owner invite (email masked), or neither. */
	private Mono<AdminBusinessDetailResponse.Owner> owner(Business b) {
		if (b.ownerUserId() != null) {
			return this.users.findById(b.ownerUserId())
				.map(user -> new AdminBusinessDetailResponse.Owner(true, user.id(), user.displayName(), user.email(), null, null))
				.defaultIfEmpty(new AdminBusinessDetailResponse.Owner(true, b.ownerUserId(), null, null, null, null));
		}
		Query invite = Query.query(Criteria.where("businessId").is(b.id()).and("businessRole").is(BusinessRole.OWNER).and("usedAt").isNull())
			.with(Sort.by(Sort.Direction.DESC, "createdAt"));
		return this.mongo.findOne(invite, BusinessInvite.class)
			.map(i -> new AdminBusinessDetailResponse.Owner(false, null, null, null,
					BusinessService.mask(this.cipher.decrypt(i.emailEnc())), i.expiresAt()))
			.defaultIfEmpty(new AdminBusinessDetailResponse.Owner(false, null, null, null, null, null));
	}

	private static Query liveWorkspaces(Business b) {
		return Query.query(Criteria.where("businessId").is(b.id()).and("archivedAt").isNull());
	}

	private static Query liveAccounts(Business b) {
		return Query.query(Criteria.where("businessId").is(b.id()).and("workspaceId").ne(null).and("deletedAt").isNull());
	}

	/** Values of the changed fields fit for the audit log: billing email and contact phone are left out. */
	private static Map<String, Object> visible(Business b, List<String> fields) {
		Map<String, Object> all = new LinkedHashMap<>();
		all.put("name", b.name());
		all.put("legalName", b.legalName());
		all.put("gstin", b.gstin());
		all.put("country", b.country());
		all.put("address", b.address());
		all.put("website", b.website());
		all.put("industry", b.industry());
		all.put("teamSize", b.teamSize());
		all.put("contactName", b.contactName());
		Map<String, Object> shown = new LinkedHashMap<>();
		for (String field : fields) {
			if (all.containsKey(field)) {
				shown.put(field, all.get(field));
			}
		}
		return shown;
	}

	private static Map<String, Object> overrides(Business.LimitOverrides overrides) {
		Map<String, Object> values = new LinkedHashMap<>();
		values.put("maxWorkspaces", (overrides == null) ? null : overrides.maxWorkspaces());
		values.put("maxLinkedAccountsPerWorkspace", (overrides == null) ? null : overrides.maxLinkedAccountsPerWorkspace());
		return values;
	}

	private Mono<Void> record(Staff caller, String action, String businessId, String label, String reason, Map<String, Object> details) {
		return this.audit.record(caller, StaffAuditService.Entry.builder()
			.action(action)
			.targetType("business")
			.targetId(businessId)
			.targetLabel(label)
			.businessId(businessId)
			.reason(reason)
			.details(details)
			.build());
	}

}
