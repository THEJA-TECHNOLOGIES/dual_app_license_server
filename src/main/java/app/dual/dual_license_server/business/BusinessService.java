package app.dual.dual_license_server.business;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Sort;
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

import app.dual.dual_license_server.auth.EmailCodeService;
import app.dual.dual_license_server.billing.PlanCatalog;
import app.dual.dual_license_server.business.dto.request.ChangeRoleRequest;
import app.dual.dual_license_server.business.dto.request.InviteMembersRequest;
import app.dual.dual_license_server.business.dto.request.OnboardBusinessRequest;
import app.dual.dual_license_server.business.dto.request.PolicyRequest;
import app.dual.dual_license_server.business.dto.request.UpdateBusinessRequest;
import app.dual.dual_license_server.business.dto.response.BusinessLimitsResponse;
import app.dual.dual_license_server.business.dto.response.BusinessResponse;
import app.dual.dual_license_server.business.dto.response.BusinessStatsResponse;
import app.dual.dual_license_server.business.dto.response.InvitePreviewResponse;
import app.dual.dual_license_server.business.dto.response.InviteWorkspaceRoleResponse;
import app.dual.dual_license_server.business.dto.response.InviteResultsResponse;
import app.dual.dual_license_server.business.dto.response.InviteResultsResponse.Outcome;
import app.dual.dual_license_server.business.dto.response.MemberResponse;
import app.dual.dual_license_server.business.dto.response.MemberDetailResponse;
import app.dual.dual_license_server.business.dto.response.MemberDeviceResponse;
import app.dual.dual_license_server.business.dto.response.MemberWorkspaceRoleResponse;
import app.dual.dual_license_server.business.dto.response.MembersResponse;
import app.dual.dual_license_server.business.dto.response.OnboardBusinessResponse;
import app.dual.dual_license_server.business.dto.response.PendingInviteResponse;
import app.dual.dual_license_server.business.dto.response.PolicyResponse;
import app.dual.dual_license_server.business.dto.response.SeatsResponse;
import app.dual.dual_license_server.business.dto.response.UsageResponse;
import app.dual.dual_license_server.business.event.BusinessDeletionCancelledEvent;
import app.dual.dual_license_server.business.event.BusinessDeletionRequestedEvent;
import app.dual.dual_license_server.business.event.BusinessOwnerInvitedEvent;
import app.dual.dual_license_server.business.event.MemberInvitedEvent;
import app.dual.dual_license_server.business.mapper.BusinessMapper;
import app.dual.dual_license_server.common.Countries;
import app.dual.dual_license_server.common.Hashes;
import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.common.PlanProperties;
import app.dual.dual_license_server.common.exception.ApiException;
import app.dual.dual_license_server.common.exception.ErrorCode;
import app.dual.dual_license_server.common.security.DataCipher;
import app.dual.dual_license_server.device.Device;
import app.dual.dual_license_server.device.Device.RevokedReason;
import app.dual.dual_license_server.device.DeviceService;
import app.dual.dual_license_server.linkedaccount.LinkedAccount;
import app.dual.dual_license_server.linkedaccount.LinkedAccountDevice;
import app.dual.dual_license_server.linkedaccount.LinkedAccountRepository;
import app.dual.dual_license_server.user.User;
import app.dual.dual_license_server.user.UserActivityDay;
import app.dual.dual_license_server.user.UserRepository;

/**
 * The Business itself: dev onboarding, invites, members, roles and the profile. The Business is
 * always the caller's own (from their membership, never from the URL) and the caller's role is
 * checked on every call: too low is 403 {@code /problems/business-role-required}; another
 * Business's member or invite is 404.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BusinessService {

	static final Duration INVITE_TTL = Duration.ofDays(7);

	/** The plan whose limits members of a RESTRICTED Business get (payment retries exhausted). */
	public static final String RESTRICTED_PLAN = "business-free";

	private final BusinessRepository businesses;

	private final BusinessMemberRepository members;

	private final BusinessInviteRepository invites;

	private final WorkspaceMemberRepository workspaceMembers;

	private final WorkspaceRepository workspaces;

	private final LinkedAccountRepository linkedAccounts;

	private final UserRepository users;

	private final DeviceService devices;

	private final PlanCatalog plans;

	private final BusinessLocks locks;

	private final DataCipher cipher;

	private final BusinessMapper mapper;

	private final ReactiveMongoTemplate mongo;

	private final TransactionalOperator transactional;

	private final ApplicationEventPublisher events;

	private final AuditService audit;

	private final EmailCodeService codes;

	private final Clock clock;

	/** The caller's membership and Business. */
	record Caller(BusinessMember member, Business business) {

		BusinessRole role() {
			return this.member.businessRole();
		}

	}

	/**
	 * Dev only ({@code POST /dev/businesses}): creates an ACTIVE Business and an OWNER invite. The
	 * owner email must not have a user (409 {@code /problems/email-in-use}). Every Business starts on
	 * the free plan; the Owner picks and pays for another in the console.
	 */
	public Mono<OnboardBusinessResponse> onboard(OnboardBusinessRequest request) {
		String ownerEmail = EmailCodeService.normalize(request.ownerEmail());
		Instant now = this.clock.instant();
		String countryCode = (request.countryCode() != null) ? Countries.normalizeCode(request.countryCode())
				: Countries.codeFor(request.country());
		Business business = Business.builder()
			.id(Ids.newId())
			.name(request.name().trim())
			.legalName(request.legalName())
			.gstin(request.gstin())
			.country((request.countryCode() != null) ? Countries.name(countryCode) : request.country())
			.countryCode(countryCode)
			.address(request.address())
			.website(request.website())
			.industry(request.industry())
			.teamSize(request.teamSize())
			.planCode(this.plans.freePlanCode(User.Edition.BUSINESS))
			.seats(0)
			.status(Business.Status.ACTIVE)
			.createdAt(now)
			.updatedAt(now)
			.build();
		String token = Hashes.randomToken();
		BusinessInvite invite = newInvite(business.id(), ownerEmail, BusinessRole.OWNER,
				!Boolean.FALSE.equals(request.ownerUsesSeat()), null, token, now)
			.withInviteeName(request.ownerName().trim());
		return this.users.findByEmail(ownerEmail)
			.flatMap(_ -> Mono.<OnboardBusinessResponse>error(new ApiException(ErrorCode.EMAIL_IN_USE)))
			.switchIfEmpty(Mono.defer(() -> this.transactional
				.transactional(this.businesses.insert(business).then(this.invites.insert(invite)))
				.doOnNext(_ -> this.events.publishEvent(new BusinessOwnerInvitedEvent(ownerEmail, request.ownerName(),
						business.name(), token, invite.expiresAt())))
				.map(_ -> new OnboardBusinessResponse(business.id(), token, invite.expiresAt()))));
	}

	/** {@code GET /v1/business}: any member. */
	public Mono<BusinessResponse> profile(String userId) {
		return caller(userId).flatMap(caller -> toResponse(caller.business(), caller.role()));
	}

	/** {@code PATCH /v1/business}: Owner; company fields only, null fields unchanged. */
	public Mono<BusinessResponse> update(String userId, UpdateBusinessRequest request) {
		return caller(userId, BusinessRole.OWNER).flatMap(caller -> {
			Business b = apply(caller.business(), request);
			List<String> fields = changedFields(request);
			return this.businesses.save(b.withUpdatedAt(this.clock.instant()))
				.flatMap(saved -> audit(caller, "business.update", "BUSINESS", saved.id(), saved.name(), Map.of("fields", fields), null)
					.then(toResponse(saved, caller.role())));
		});
	}

	/** {@code POST /v1/business/deletion-request/code}: Owner. Emails them the code the request needs. */
	public Mono<Void> startDeletionRequest(String userId, String clientIp) {
		return deletionCaller(userId).flatMap(caller -> this.users.findById(userId)
			.flatMap(owner -> this.codes.startBusinessDeletion(owner.email(), caller.business().name(), clientIp)));
	}

	/** The Owner, or 409 {@code /problems/deletion-already-requested} while a request is pending. */
	private Mono<Caller> deletionCaller(String userId) {
		return caller(userId, BusinessRole.OWNER).flatMap(caller -> (caller.business().deletionRequestedAt() != null)
				? Mono.error(new ApiException(ErrorCode.DELETION_ALREADY_REQUESTED)) : Mono.just(caller));
	}

	/**
	 * {@code POST /v1/business/deletion-request}: Owner, with the emailed code. Records the request (409
	 * {@code /problems/deletion-already-requested} while one is pending, which leaves the code
	 * unused), audits it and tells support.
	 */
	public Mono<Void> requestDeletion(String userId, String reason, String code) {
		String why = reason.trim();
		return deletionCaller(userId).flatMap(caller -> this.users.findById(userId)
			.flatMap(owner -> this.codes.verifyBusinessDeletion(owner.email(), code))
			.thenReturn(caller)).flatMap(caller -> {
			Instant now = this.clock.instant();
			// One conditional update, so two requests at once can't both pass.
			Query pending = Query.query(Criteria.where("_id").is(caller.business().id()).and("deletionRequestedAt").isNull()
				.and("status").ne(Business.Status.DELETED));
			return this.mongo.updateFirst(pending, new Update().set("deletionRequestedAt", now).set("deletionRequestReason", why)
				.set("updatedAt", now), Business.class)
				.flatMap(result -> (result.getModifiedCount() == 0)
						? Mono.<Void>error(new ApiException(ErrorCode.DELETION_ALREADY_REQUESTED))
						: audit(caller, "business.deletion-request", "BUSINESS", caller.business().id(), caller.business().name(), null, why))
				.doOnSuccess(_ -> this.events.publishEvent(new BusinessDeletionRequestedEvent(caller.business().id(),
						caller.business().name(), why, now)));
		});
	}

	/**
	 * {@code DELETE /v1/business/deletion-request}: Owner. Clears the pending request (409
	 * {@code /problems/no-deletion-request} when there is none), audits it and tells support.
	 */
	public Mono<Void> cancelDeletionRequest(String userId) {
		return caller(userId, BusinessRole.OWNER).flatMap(caller -> {
			Instant now = this.clock.instant();
			// One conditional update, so two cancels at once can't both pass.
			Query pending = Query.query(Criteria.where("_id").is(caller.business().id()).and("deletionRequestedAt").ne(null)
				.and("status").ne(Business.Status.DELETED));
			return this.mongo.updateFirst(pending, new Update().unset("deletionRequestedAt").unset("deletionRequestReason")
				.set("updatedAt", now), Business.class)
				.flatMap(result -> (result.getModifiedCount() == 0)
						? Mono.<Void>error(new ApiException(ErrorCode.NO_DELETION_REQUEST))
						: audit(caller, "business.deletion-cancel", "BUSINESS", caller.business().id(), caller.business().name(), null, null))
				.doOnSuccess(_ -> this.events.publishEvent(new BusinessDeletionCancelledEvent(caller.business().id(),
						caller.business().name(), now)));
		});
	}

	/** The company fields of {@code request} applied to {@code b} (null fields unchanged); not saved. */
	public Business apply(Business b, UpdateBusinessRequest request) {
		if (request.name() != null) {
			b = b.withName(requireText(request.name(), "name"));
		}
		if (request.legalName() != null) {
			b = b.withLegalName(request.legalName());
		}
		if (request.gstin() != null) {
			b = b.withGstin(request.gstin());
		}
		if (request.countryCode() != null) {
			String code = Countries.normalizeCode(request.countryCode());
			b = b.withCountryCode(code).withCountry(Countries.name(code));
		}
		else if (request.country() != null) {
			b = b.withCountry(request.country()).withCountryCode(Countries.codeFor(request.country()));
		}
		if (request.address() != null) {
			b = b.withAddress(request.address());
		}
		if (request.website() != null) {
			b = b.withWebsite(request.website());
		}
		if (request.industry() != null) {
			b = b.withIndustry(request.industry());
		}
		if (request.teamSize() != null) {
			b = b.withTeamSize(request.teamSize());
		}
		return b;
	}

	/** The names of the fields {@code request} changes. */
	public static List<String> changedFields(UpdateBusinessRequest request) {
		List<String> fields = new ArrayList<>();
		Object[][] given = { { "name", request.name() }, { "legalName", request.legalName() }, { "gstin", request.gstin() },
				{ "country", (request.countryCode() != null) ? request.countryCode() : request.country() },
				{ "countryCode", request.countryCode() }, { "address", request.address() }, { "website", request.website() },
				{ "industry", request.industry() }, { "teamSize", request.teamSize() } };
		for (Object[] field : given) {
			if (field[1] != null) {
				fields.add((String) field[0]);
			}
		}
		return fields;
	}

	/**
	 * {@code GET /v1/business/stats}: Owner or Admin. Computed live from members, devices, linked
	 * accounts and user activity days (IST days, as recorded).
	 */
	public Mono<BusinessStatsResponse> stats(String userId) {
		return caller(userId, BusinessRole.OWNER, BusinessRole.ADMIN).flatMap(caller -> {
			Business b = caller.business();
			Instant now = this.clock.instant();
			LocalDate today = LocalDate.ofInstant(now, UserActivityDay.ACTIVITY_ZONE);
			BusinessLimitsResponse limits = limits(b);
			Criteria liveAccounts = Criteria.where("businessId").is(b.id()).and("workspaceId").ne(null).and("deletedAt").isNull();
			Mono<List<String>> memberIds = this.members.findByBusinessId(b.id()).map(BusinessMember::userId).collectList();
			Mono<List<Workspace>> live = this.workspaces.findByBusinessIdOrderByCreatedAtAsc(b.id())
				.filter(w -> w.archivedAt() == null)
				.collectList();
			return memberIds.flatMap(ids -> {
				Query activity = Query.query(Criteria.where("userId").in(ids).and("day").gte(today.minusDays(29).toString()));
				Mono<Map<String, Set<String>>> usersPerDay = this.mongo.find(activity, UserActivityDay.class)
					.collect(TreeMap::new, (days, day) -> days.computeIfAbsent(day.day(), _ -> new HashSet<>()).add(day.userId()));
				Mono<Long> devicesSignedIn = this.mongo.count(Query.query(Criteria.where("userId").in(ids).and("revokedAt").isNull()
					.and("platform").ne(Device.Platform.WEB)), Device.class);
				return Mono.zip(seats(b, now), live, usersPerDay, devicesSignedIn,
						this.mongo.count(Query.query(liveAccounts), LinkedAccount.class),
						this.mongo.count(Query.query(Criteria.where("businessId").is(b.id()).and("workspaceId").ne(null)
							.and("deletedAt").isNull().and("createdAt").gte(now.minus(Duration.ofDays(30)))), LinkedAccount.class),
						this.locks.locks(b))
					.flatMap(found -> Flux.fromIterable(found.getT2())
						.concatMap(w -> this.linkedAccounts.countByWorkspaceIdAndDeletedAtIsNull(w.id())
							.map(count -> new BusinessStatsResponse.WorkspaceUsage(w.id(), w.name(), count,
									limits.linkedAccountsPerWorkspace(), found.getT7().workspaceIds().contains(w.id()))))
						.collectList()
						.map(perWorkspace -> {
							SeatsResponse seats = found.getT1();
							Map<String, Set<String>> days = found.getT3();
							List<BusinessStatsResponse.Day> perDay = new ArrayList<>();
							Set<String> lastWeek = new HashSet<>();
							for (int i = 29; i >= 0; i--) {
								String date = today.minusDays(i).toString();
								Set<String> active = days.getOrDefault(date, Set.of());
								perDay.add(new BusinessStatsResponse.Day(date, active.size()));
								if (i < 7) {
									lastWeek.addAll(active);
								}
							}
							return new BusinessStatsResponse(
									new BusinessStatsResponse.Seats(seats.used(), seats.total(), seats.invited()),
									new UsageResponse(found.getT2().size(), limits.workspaces()),
									new BusinessStatsResponse.LinkedAccounts(found.getT5(), found.getT6()),
									new BusinessStatsResponse.ActiveMembers(days.getOrDefault(today.toString(), Set.of()).size(),
											lastWeek.size()),
									found.getT4(), perDay, perWorkspace);
						}));
			});
		});
	}

	/** {@code GET /v1/business/policy}: Owner or Admin. */
	public Mono<PolicyResponse> policy(String userId) {
		return caller(userId, BusinessRole.OWNER, BusinessRole.ADMIN)
			.map(caller -> this.mapper.policyOf(caller.business(), limits(caller.business()).appLock()));
	}

	/**
	 * {@code PUT /v1/business/policy}: Owner or Admin. {@code maxDevicesPerMember} must be 1 or
	 * more and within the plan's device limit (any number on unlimited plans); {@code requireLock}
	 * needs a plan with App Lock (else 400), and without one the stored value is kept. Nothing
	 * existing changes: narrower rules only block new linked accounts and devices.
	 */
	public Mono<PolicyResponse> updatePolicy(String userId, PolicyRequest request) {
		return caller(userId, BusinessRole.OWNER, BusinessRole.ADMIN).flatMap(caller -> {
			Business b = caller.business();
			Integer max = request.maxDevicesPerMember();
			int planMax = this.plans.maxDevices(effectivePlanCode(b));
			if (max != null && (max < 1 || (planMax != PlanProperties.UNLIMITED && max > planMax))) {
				return Mono.error(badField("maxDevicesPerMember",
						(planMax == PlanProperties.UNLIMITED) ? "must be 1 or more" : "must be between 1 and " + planMax));
			}
			boolean planAppLock = limits(b).appLock();
			if (request.requireLock() && !planAppLock) {
				return Mono.error(badField("requireLock", "Your plan doesn't include App Lock"));
			}
			// Without App Lock the console can only send false, so the stored choice is kept for when the plan has it again.
			boolean lock = planAppLock ? request.requireLock() : b.policyOrDefault().requireLock();
			Business.Policy policy = new Business.Policy(lock, request.allowedTypes(), max);
			Map<String, Object> details = new LinkedHashMap<>();
			details.put("requireLock", request.requireLock());
			details.put("allowedTypes", policy.allowedTypes().stream().map(Enum::name).sorted().toList());
			details.put("maxDevicesPerMember", (max == null) ? "plan" : max);
			return this.businesses.save(b.withPolicy(policy).withUpdatedAt(this.clock.instant()))
				.flatMap(saved -> audit(caller, "policy.update", "POLICY", saved.id(), saved.name(), details, null)
					.thenReturn(this.mapper.policyOf(saved, planAppLock)));
		});
	}

	/**
	 * {@code POST /v1/business/invites}: Owner or Admin; ADMIN and BILLING only by the Owner, OWNER
	 * never. Personal emails and existing members are refused per email. New invites must fit the
	 * free seats or nothing is sent (409 {@code /problems/not-enough-seats}); a pending email is
	 * re-sent with a new token and 7 more days. {@code workspaceRoles} (non-archived workspaces of
	 * this Business, 404 otherwise; never for Billing, 409; not locked ones, 409
	 * {@code /problems/plan-limit-locked}) are given on join.
	 */
	public Mono<InviteResultsResponse> invite(String userId, InviteMembersRequest request) {
		BusinessRole role = request.businessRole();
		if (role == BusinessRole.OWNER) {
			return Mono.error(badField("businessRole", "can't be OWNER"));
		}
		Set<String> emails = new LinkedHashSet<>();
		request.emails().forEach(email -> emails.add(EmailCodeService.normalize(email)));
		List<BusinessInvite.WorkspaceGrant> grants = (request.workspaceRoles() == null) ? List.of()
				: request.workspaceRoles().stream().map(g -> new BusinessInvite.WorkspaceGrant(g.workspaceId(), g.role())).toList();
		if (grants.stream().map(BusinessInvite.WorkspaceGrant::workspaceId).distinct().count() < grants.size()) {
			return Mono.error(badField("workspaceRoles", "a workspace may appear only once"));
		}
		return caller(userId, BusinessRole.OWNER, BusinessRole.ADMIN).flatMap(caller -> {
			if (role != null && caller.role() != BusinessRole.OWNER) {
				return Mono.error(new ApiException(ErrorCode.BUSINESS_ROLE_REQUIRED));
			}
			if (role == BusinessRole.BILLING && !grants.isEmpty()) {
				return Mono.error(new ApiException(ErrorCode.INVALID_WORKSPACE_MEMBER));
			}
			Instant now = this.clock.instant();
			return Flux.fromIterable(grants)
				.concatMap(grant -> this.workspaces.findById(grant.workspaceId())
					.filter(w -> w.businessId().equals(caller.business().id()) && w.archivedAt() == null)
					.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.WORKSPACE_NOT_FOUND))))
				.then(this.locks.requireUnlocked(caller.business(), grants.stream().map(BusinessInvite.WorkspaceGrant::workspaceId).toList()))
				.thenMany(Flux.fromIterable(emails))
				.concatMap(email -> classify(caller.business(), email, now))
				.collectList()
				.flatMap(results -> {
					// Billing members use only the console, so their invites take no seat.
					long needed = (role == BusinessRole.BILLING) ? 0
							: results.stream().filter(r -> r.outcome() == Outcome.INVITED).count();
					return seats(caller.business(), now).flatMap(seats -> (needed > seats.free())
							? Mono.error(new ApiException(ErrorCode.NOT_ENOUGH_SEATS,
									"Only " + seats.free() + " seat(s) free for " + needed + " invite(s).")
								.with("freeSeats", seats.free())
								.with("needed", needed))
							: send(caller, role, grants, results, now));
				});
		});
	}

	/** {@code DELETE /v1/business/invites/{id}}: Owner or Admin; a pending invite of the caller's Business. */
	public Mono<Void> revokeInvite(String userId, String inviteId) {
		return caller(userId, BusinessRole.OWNER, BusinessRole.ADMIN)
			.flatMap(caller -> this.invites.findById(inviteId)
				.filter(invite -> invite.businessId().equals(caller.business().id()) && invite.isPending(this.clock.instant())))
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.INVITE_NOT_FOUND)))
			.flatMap(invite -> this.invites.delete(invite)
				.then(caller(userId).flatMap(caller -> audit(caller, "invite.revoke", "INVITE", invite.id(),
						mask(this.cipher.decrypt(invite.emailEnc())), null, null))));
	}

	/**
	 * {@code POST /v1/business/invites/{id}/resend}: Owner or Admin, by the rules of {@link #invite}
	 * (only the Owner for a Business role; 409 when the email got an account elsewhere or a
	 * workspace is locked). A pending invite gets a new link for 7 more days and keeps its roles.
	 */
	public Mono<PendingInviteResponse> resendInvite(String userId, String inviteId) {
		Instant now = this.clock.instant();
		String token = Hashes.randomToken();
		return caller(userId, BusinessRole.OWNER, BusinessRole.ADMIN).flatMap(caller -> this.invites.findById(inviteId)
			.filter(invite -> invite.businessId().equals(caller.business().id()) && invite.isPending(now))
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.INVITE_NOT_FOUND)))
			.flatMap(invite -> {
				if (invite.businessRole() != null && caller.role() != BusinessRole.OWNER) {
					return Mono.error(new ApiException(ErrorCode.BUSINESS_ROLE_REQUIRED));
				}
				String email = this.cipher.decrypt(invite.emailEnc());
				return classify(caller.business(), email, now)
					.flatMap(result -> switch (result.outcome()) {
						case EMAIL_IS_PERSONAL -> Mono.<Map<String, Workspace>>error(new ApiException(ErrorCode.EMAIL_IS_PERSONAL));
						case ALREADY_MEMBER -> Mono.<Map<String, Workspace>>error(new ApiException(ErrorCode.EMAIL_IN_USE));
						default -> liveWorkspaces(caller.business().id());
					})
					.flatMap(live -> {
						// Workspaces archived since are skipped on joining, so they don't stop a resend.
						List<InviteWorkspaceRoleResponse> roles = inviteRoles(invite, live);
						List<String> workspaceIds = roles.stream().map(InviteWorkspaceRoleResponse::workspaceId).toList();
						return this.locks.requireUnlocked(caller.business(), workspaceIds)
							.then(inviterName(userId).defaultIfEmpty(""))
							.flatMap(inviter -> this.invites.save(invite.withTokenHash(Hashes.sha256(token)).withInvitedBy(userId)
								.withCreatedAt(now).withExpiresAt(now.plus(INVITE_TTL)))
								.doOnNext(saved -> this.events.publishEvent(new MemberInvitedEvent(email, caller.business().name(),
										inviter.isEmpty() ? null : inviter, saved.businessRole(), token, saved.expiresAt(), workspaceIds))))
							.flatMap(saved -> audit(caller, "invite.send", "INVITE", saved.id(), mask(email),
									Map.of("businessRole", roleName(saved.businessRole()), "workspaces", workspaceIds.size()), null)
								.thenReturn(this.mapper.toPendingInvite(saved, roles, this.cipher)));
					});
			}));
	}

	/** The invite's workspace roles in the given (non-archived) workspaces, with their names. */
	private List<InviteWorkspaceRoleResponse> inviteRoles(BusinessInvite invite, Map<String, Workspace> live) {
		return (invite.workspaceRoles() == null) ? List.of() : invite.workspaceRoles().stream()
			.filter(grant -> live.containsKey(grant.workspaceId()))
			.map(grant -> this.mapper.toInviteWorkspaceRole(live.get(grant.workspaceId()), grant.role()))
			.toList();
	}

	private Mono<Map<String, Workspace>> liveWorkspaces(String businessId) {
		return this.workspaces.findByBusinessIdOrderByCreatedAtAsc(businessId)
			.filter(w -> w.archivedAt() == null)
			.collectMap(Workspace::id);
	}

	/** {@code GET /v1/business/invites/{token}} (public): 404 for an unknown token. */
	public Mono<InvitePreviewResponse> preview(String token) {
		Instant now = this.clock.instant();
		return this.invites.findByTokenHash(Hashes.sha256(token))
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.INVITE_NOT_FOUND)))
			.flatMap(invite -> this.businesses.findById(invite.businessId())
				.zipWith(inviterName(invite.invitedBy()).defaultIfEmpty(""))
				.map(found -> new InvitePreviewResponse(found.getT1().name(), mask(this.cipher.decrypt(invite.emailEnc())),
						invite.businessRole(), found.getT2().isEmpty() ? null : found.getT2(), invite.expiresAt(),
						(invite.usedAt() != null) ? InvitePreviewResponse.Status.USED
								: invite.expiresAt().isAfter(now) ? InvitePreviewResponse.Status.VALID
										: InvitePreviewResponse.Status.EXPIRED,
						(invite.businessRole() == BusinessRole.OWNER) ? invite.inviteeName() : null)));
	}

	/**
	 * {@code GET /v1/business/members}: Owner and Admin see everything; Billing sees names and
	 * roles only (no invites).
	 */
	public Mono<MembersResponse> members(String userId) {
		return caller(userId, BusinessRole.OWNER, BusinessRole.ADMIN, BusinessRole.BILLING)
			.flatMap(caller -> members(caller.business().id(), caller.role() == BusinessRole.BILLING));
	}

	/** A Business's members (and pending invites unless {@code billing}), as the console lists them; also for Theja Admin. */
	public Mono<MembersResponse> members(String businessId, boolean billing) {
		Mono<Map<String, Workspace>> live = liveWorkspaces(businessId);
		Mono<List<MemberResponse>> members = live.flatMap(workspaces -> this.members.findByBusinessId(businessId)
			.concatMap(member -> this.users.findById(member.userId())
				.flatMap(user -> billing ? Mono.just(this.mapper.toBillingView(member, user))
						: this.devices.countAppDevices(user.id())
							.zipWith(lastActiveDay(user.id()).defaultIfEmpty(""))
							.zipWith(workspaceRoles(user.id(), workspaces))
							.map(extra -> this.mapper.toMember(member, user, extra.getT1().getT1(),
									extra.getT1().getT2().isEmpty() ? null : extra.getT1().getT2(), extra.getT2()))))
			.collectList());
		return members.zipWith(billing ? Mono.just(List.<PendingInviteResponse>of())
				: live.flatMap(workspaces -> this.invites
					.findByBusinessIdAndUsedAtIsNullAndExpiresAtAfterOrderByCreatedAtAsc(businessId, this.clock.instant())
					.map(invite -> this.mapper.toPendingInvite(invite, inviteRoles(invite, workspaces), this.cipher))
					.collectList()))
			.map(found -> new MembersResponse(found.getT1(), found.getT2()));
	}

	/** The member's roles in the given (non-archived) workspaces. */
	private Mono<List<MemberWorkspaceRoleResponse>> workspaceRoles(String userId, Map<String, Workspace> workspaces) {
		return this.workspaceMembers.findByUserId(userId)
			.filter(role -> workspaces.containsKey(role.workspaceId()))
			.map(role -> this.mapper.toMemberWorkspaceRole(workspaces.get(role.workspaceId()), role.role()))
			.collectList();
	}

	/**
	 * {@code GET /v1/business/members/{userId}}: Owner or Admin. Profile, roles in non-archived
	 * workspaces, app devices (wiped ones until the wipe is received) and the device limit.
	 */
	public Mono<MemberDetailResponse> member(String userId, String targetUserId) {
		return caller(userId, BusinessRole.OWNER, BusinessRole.ADMIN)
			.flatMap(caller -> this.members.findByBusinessIdAndUserId(caller.business().id(), targetUserId)
				.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.MEMBER_NOT_FOUND)))
				.flatMap(target -> this.users.findById(targetUserId).flatMap(user -> this.workspaces
					.findByBusinessIdOrderByCreatedAtAsc(caller.business().id())
					.filter(w -> w.archivedAt() == null)
					.collectMap(Workspace::id)
					.flatMap(live -> workspaceRoles(targetUserId, live))
					.zipWith(this.devices.memberDevices(targetUserId))
					.zipWith(this.devices.deviceLimit(targetUserId, effectivePlanCode(caller.business())))
					.zipWith(lastActiveDay(targetUserId).defaultIfEmpty(""))
					.map(t -> this.mapper.toMemberDetail(target, user, t.getT2().isEmpty() ? null : t.getT2(), t.getT1().getT1().getT1(),
							this.mapper.toMemberDevices(t.getT1().getT1().getT2()), t.getT1().getT2())))));
	}

	/** Signs a member out of one device (as {@code DELETE /v1/devices/{id}}); 404 if not theirs. */
	public Mono<Void> signOutDevice(String userId, String targetUserId, String deviceId) {
		return deviceTarget(userId, targetUserId).flatMap(caller -> this.devices.memberDevices(targetUserId)
			.flatMap(list -> this.devices.remove(targetUserId, deviceId, RevokedReason.REMOVED)
				.then(auditMember(caller, "member.device-sign-out", targetUserId, list.stream()
					.filter(device -> device.id().equals(deviceId))
					.findFirst()
					.map(device -> Map.<String, Object>of("device", AuditService.deviceLabel(device)))
					.orElse(null), null))));
	}

	/** Signs a member out of all their Dual App devices; console (WEB) sessions stay. */
	public Mono<Void> signOutAll(String userId, String targetUserId) {
		return deviceTarget(userId, targetUserId).flatMap(caller -> this.devices.revokeAppDevices(targetUserId)
			.then(auditMember(caller, "member.sign-out-all", targetUserId, null, null)));
	}

	/**
	 * Remote wipe: marks the member's active app devices for wiping and signs them out; each
	 * learns it on its next refresh (403 {@code /problems/device-wiped}). The member stays.
	 */
	public Mono<List<MemberDeviceResponse>> wipe(String userId, String targetUserId) {
		return deviceTarget(userId, targetUserId).flatMap(caller -> this.devices.wipeAppDevices(targetUserId)
			.flatMap(wiped -> auditMember(caller, "member.wipe", targetUserId, Map.of("devices", wiped.size()), null)
				.thenReturn(this.mapper.toMemberDevices(wiped))));
	}

	/**
	 * {@code PATCH /v1/business/members/{userId}}: Owner or Admin. Only the Owner grants or removes
	 * ADMIN and BILLING; nobody sets OWNER; Admins can't change the Owner or other Admins. To
	 * BILLING frees the seat, removes workspace roles and revokes app devices; from BILLING needs a
	 * free seat (409 {@code /problems/not-enough-seats}).
	 */
	public Mono<Void> changeRole(String userId, String targetUserId, ChangeRoleRequest request) {
		BusinessRole role = request.businessRole();
		if (role == BusinessRole.OWNER) {
			return Mono.error(badField("businessRole", "can't be OWNER; transfer ownership instead"));
		}
		return target(userId, targetUserId).flatMap(found -> {
			Caller caller = found.getT1();
			BusinessMember target = found.getT2();
			if (caller.role() == BusinessRole.ADMIN && (role != null || target.businessRole() != null)) {
				// Admins can neither grant nor remove ADMIN or BILLING.
				return Mono.error(new ApiException(ErrorCode.BUSINESS_ROLE_REQUIRED));
			}
			BusinessMember changed = target.withBusinessRole(role).withAccessChangedAt(this.clock.instant());
			Mono<Void> audited = auditMember(caller, "member.role-change", target.userId(),
					Map.of("from", roleName(target.businessRole()), "to", roleName(role)), null);
			if (role == BusinessRole.BILLING && target.businessRole() != BusinessRole.BILLING) {
				return this.transactional.transactional(this.members.save(changed.withUsesSeat(false))
					.then(this.workspaceMembers.deleteByUserId(target.userId())))
					.then(this.devices.revokeAppDevices(target.userId()))
					.then(audited);
			}
			boolean leavesBilling = target.businessRole() == BusinessRole.BILLING && role != BusinessRole.BILLING;
			// A plain member always has a seat, so an Admin without one needs it too.
			if (leavesBilling || (role == null && !target.usesSeat())) {
				return needSeat(caller.business()).then(this.members.save(changed.withUsesSeat(true))).then(audited);
			}
			return this.members.save(changed).then(audited);
		});
	}

	/** {@code PATCH /v1/business/members/{userId}/seat}: Owner only, themself included; see {@link #setSeat}. */
	public Mono<Void> changeSeat(String userId, String targetUserId, boolean usesSeat) {
		return caller(userId, BusinessRole.OWNER).flatMap(caller -> setSeat(caller.business(), targetUserId, usesSeat)
			.flatMap(changed -> changed
					? auditMember(caller, "member.seat-change", targetUserId, Map.of("usesSeat", usesSeat), null) : Mono.empty()));
	}

	/**
	 * Gives a member a Dual App seat (409 {@code /problems/not-enough-seats} when none is free) or
	 * takes it back, which signs out their app devices. Only the Owner and Admins can be without one:
	 * 400 on {@code usesSeat} for taking a plain member's or giving a Billing member's. False when
	 * nothing changed. Not audited (the caller audits). Also used by Theja Admin.
	 */
	public Mono<Boolean> setSeat(Business business, String targetUserId, boolean usesSeat) {
		return this.members.findByBusinessIdAndUserId(business.id(), targetUserId)
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.MEMBER_NOT_FOUND)))
			.flatMap(target -> {
				if (usesSeat && target.businessRole() == BusinessRole.BILLING) {
					return Mono.error(badField("usesSeat", "a Billing member can't have a seat"));
				}
				if (!usesSeat && target.businessRole() == null) {
					return Mono.error(badField("usesSeat", "only the Owner and Admins can be without a seat"));
				}
				if (target.usesSeat() == usesSeat) {
					return Mono.just(false);
				}
				Mono<BusinessMember> save = this.members.save(target.withUsesSeat(usesSeat).withAccessChangedAt(this.clock.instant()));
				return (usesSeat ? needSeat(business).then(save).then() : save.then(this.devices.revokeAppDevices(targetUserId)))
					.thenReturn(true);
			});
	}

	/** Suspends a member: keeps the seat and roles, revokes all their devices. */
	public Mono<Void> suspend(String userId, String targetUserId, String reason) {
		if (!StringUtils.hasText(reason)) {
			return Mono.error(badField("reason", "must not be blank"));
		}
		return target(userId, targetUserId)
			.flatMap(found -> this.members.save(found.getT2()
				.withStatus(BusinessMember.Status.SUSPENDED)
				.withSuspendedReason(reason.trim()))
				.then(this.devices.revokeAll(targetUserId, RevokedReason.SUSPENDED))
				.then(auditMember(found.getT1(), "member.suspend", targetUserId, null, reason.trim())));
	}

	public Mono<Void> resume(String userId, String targetUserId) {
		return target(userId, targetUserId)
			.flatMap(found -> this.members.save(found.getT2().withStatus(BusinessMember.Status.ACTIVE).withSuspendedReason(null))
				.then(auditMember(found.getT1(), "member.resume", targetUserId, null, null)));
	}

	/**
	 * Removes a member: deletes the membership and workspace roles and disables the user (one
	 * transaction), then wipes their app devices and revokes all their devices. The seat is free; a later re-invite re-activates the same user.
	 */
	public Mono<Void> remove(String userId, String targetUserId, String reason) {
		return target(userId, targetUserId)
			.flatMap(found -> removeMember(found.getT2())
				.then(auditMember(found.getT1(), "member.remove", targetUserId, null,
						StringUtils.hasText(reason) ? reason.trim() : null)));
	}

	/**
	 * Takes the member out of their Business: membership and workspace roles deleted (seat freed),
	 * user DISABLED without a Business, app devices wiped, all devices revoked. Not audited (the
	 * caller audits). Also used by account deletion.
	 */
	public Mono<Void> removeMember(BusinessMember member) {
		String targetUserId = member.userId();
		return this.transactional.transactional(this.members.delete(member)
				.then(this.workspaceMembers.deleteByUserId(targetUserId))
				.then(this.users.findById(targetUserId))
				.flatMap(user -> this.users.save(user.withStatus(User.Status.DISABLED).withBusinessId(null))))
			.then(this.devices.wipeAppDevices(targetUserId))
			.then(this.devices.revokeAll(targetUserId, RevokedReason.SIGNED_OUT));
	}

	/**
	 * Sets the Business's plan and seats and every member's {@code planCode}, in one transaction
	 * (admin plan change and billing). {@code accessChangedAt} is not touched. Members of a
	 * RESTRICTED Business get {@code business-free} instead (see {@link #effectivePlanCode}).
	 */
	public Mono<Business> applyPlan(Business before, String planCode, int seats) {
		Business after = before.withPlanCode(planCode).withSeats(seats).withUpdatedAt(this.clock.instant());
		return this.transactional.transactional(this.businesses.save(after)
			.flatMap(saved -> setMembersPlan(saved.id(), effectivePlanCode(saved)).thenReturn(saved)));
	}

	/** Sets every member's {@code planCode}. */
	public Mono<Void> setMembersPlan(String businessId, String planCode) {
		return this.mongo.find(Query.query(Criteria.where("businessId").is(businessId)), BusinessMember.class)
			.map(BusinessMember::userId)
			.collectList()
			.flatMap(ids -> this.mongo.updateMulti(Query.query(Criteria.where("_id").in(ids)), new Update().set("planCode", planCode),
					User.class))
			.then();
	}

	/** The plan whose limits a Business's members get: {@code business-free} while RESTRICTED, else its own. */
	public static String effectivePlanCode(Business business) {
		return (business.status() == Business.Status.RESTRICTED) ? RESTRICTED_PLAN : business.planCode();
	}

	/**
	 * Theja Admin deletes {@code business}, in an order that is safe to repeat: pending and used
	 * invites first (so no one joins meanwhile); then each member, devices wiped and revoked before
	 * the usual removal (a failure there leaves the membership, so a retry finds it again); then the
	 * workspaces' linked accounts as tombstones, their device rows, workspace roles and workspaces;
	 * and last the Business as a DELETED tombstone (invoice and tax fields kept; logo and policy
	 * cleared). Not one transaction: after a failure part-way the Business is not DELETED
	 * yet and a second call finishes the job. Not audited (the caller audits).
	 */
	public Mono<Business> deleteBusiness(Business business) {
		String id = business.id();
		return this.mongo.remove(ofBusiness(id), BusinessInvite.class)
			.thenMany(this.members.findByBusinessId(id))
			.concatMap(member -> this.devices.wipeAppDevices(member.userId())
				.then(this.devices.revokeAll(member.userId(), RevokedReason.SIGNED_OUT))
				.then(removeMember(member)))
			.then(Mono.defer(() -> {
				Instant now = this.clock.instant();
				return this.mongo.updateMulti(Query.query(Criteria.where("businessId").is(id).and("deletedAt").isNull()),
						new Update().set("deletedAt", now).set("updatedAt", now).inc("version", 1), LinkedAccount.class)
					.then(this.mongo.remove(ofBusiness(id), LinkedAccountDevice.class))
					.then(this.mongo.remove(ofBusiness(id), WorkspaceMember.class))
					.then(this.mongo.remove(ofBusiness(id), Workspace.class))
					.then(this.businesses.save(business.withStatus(Business.Status.DELETED)
						.withDeletedAt(now)
						.withUpdatedAt(now)
						.withLogoUrl(null)
						.withPolicy(null)));
			}));
	}

	/** Who gets a Business's billing emails, and the name to greet. */
	public record BillingRecipient(String email, String name) {
	}

	/**
	 * The Owner, who gets every email about the Business: their current email and name; before they
	 * join, the latest unused Owner invite's email (greeted by the Business name). Empty, with a
	 * warning, when there is neither.
	 */
	public Mono<BillingRecipient> billingRecipient(Business business) {
		Mono<BillingRecipient> owner = (business.ownerUserId() == null) ? Mono.empty()
				: this.users.findById(business.ownerUserId())
					.filter(user -> user.email() != null)
					.map(user -> new BillingRecipient(user.email(), user.displayName()));
		Query invite = Query.query(Criteria.where("businessId").is(business.id()).and("businessRole").is(BusinessRole.OWNER)
			.and("usedAt").isNull()).with(Sort.by(Sort.Direction.DESC, "createdAt"));
		return owner
			.switchIfEmpty(Mono.defer(() -> this.mongo.findOne(invite, BusinessInvite.class)
				.map(found -> new BillingRecipient(this.cipher.decrypt(found.emailEnc()), business.name()))))
			.switchIfEmpty(Mono.fromRunnable(() -> log.warn("Business {} has no Owner or Owner invite: billing email skipped",
					business.id())));
	}

	private static Query ofBusiness(String businessId) {
		return Query.query(Criteria.where("businessId").is(businessId));
	}

	/**
	 * {@code POST /v1/business/transfer-owner}: Owner; the target must be an ACTIVE ADMIN or BILLING
	 * member (409 {@code /problems/invalid-transfer-target}). Roles swap in one transaction.
	 */
	public Mono<Void> transferOwner(String userId, String targetUserId) {
		return caller(userId, BusinessRole.OWNER)
			.flatMap(caller -> transferOwner(caller.business(), targetUserId)
				.then(auditMember(caller, "owner.transfer", targetUserId, null, null)));
	}

	/**
	 * Makes {@code targetUserId} (an ACTIVE ADMIN or BILLING member, else 409
	 * {@code /problems/invalid-transfer-target}) the Owner; the current Owner becomes ADMIN. One
	 * transaction; not audited (the caller audits). Also used by Theja Admin.
	 */
	public Mono<Void> transferOwner(Business business, String targetUserId) {
		return this.members.findByBusinessIdAndUserId(business.id(), targetUserId)
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.MEMBER_NOT_FOUND)))
			.flatMap(target -> {
				boolean valid = target.status() == BusinessMember.Status.ACTIVE
						&& (target.businessRole() == BusinessRole.ADMIN || target.businessRole() == BusinessRole.BILLING);
				if (!valid) {
					return Mono.error(new ApiException(ErrorCode.INVALID_TRANSFER_TARGET));
				}
				Instant now = this.clock.instant();
				// A member without a seat (Billing, or an Admin) becoming Owner takes one.
				Mono<Void> seat = !target.usesSeat() ? needSeat(business) : Mono.empty();
				Mono<Void> demote = (business.ownerUserId() == null) ? Mono.empty()
						: this.members.findByBusinessIdAndUserId(business.id(), business.ownerUserId())
							.flatMap(owner -> this.members.save(owner.withBusinessRole(BusinessRole.ADMIN).withAccessChangedAt(now)))
							.then();
				return seat.then(this.transactional.transactional(this.members.save(target.withBusinessRole(BusinessRole.OWNER)
						.withUsesSeat(true).withAccessChangedAt(now))
					.then(demote)
					.then(this.businesses.save(business.withOwnerUserId(targetUserId).withUpdatedAt(now))))).then();
			});
	}

	/** What {@link #resendOwnerInvite} did: the new expiry and the old and new Owner emails, masked (old null if none). */
	public record OwnerInviteResent(Instant expiresAt, String oldEmailMasked, String newEmailMasked) {
	}

	/**
	 * Theja Admin, only while the Owner hasn't joined (else 409 {@code /problems/owner-already-joined}):
	 * with {@code ownerEmail}, or when no Owner invite is left, a new OWNER invite for that email
	 * replaces any pending one (400 on {@code ownerEmail} when there is neither); otherwise the
	 * pending invite gets a new link for 7 more days. Emailed either way. The caller checks that
	 * {@code ownerEmail} is free and audits.
	 */
	public Mono<OwnerInviteResent> resendOwnerInvite(Business business, String ownerEmail, String ownerName) {
		if (business.ownerUserId() != null) {
			return Mono.error(new ApiException(ErrorCode.OWNER_ALREADY_JOINED));
		}
		Query ownerInvites = Query.query(Criteria.where("businessId").is(business.id()).and("businessRole").is(BusinessRole.OWNER)
			.and("usedAt").isNull());
		Instant now = this.clock.instant();
		String token = Hashes.randomToken();
		return this.mongo.find(Query.of(ownerInvites).with(Sort.by(Sort.Direction.DESC, "createdAt")), BusinessInvite.class)
			.next()
			.map(Optional::of)
			.defaultIfEmpty(Optional.empty())
			.flatMap(found -> {
				String oldEmail = found.map(invite -> this.cipher.decrypt(invite.emailEnc())).orElse(null);
				Mono<BusinessInvite> saved;
				String email;
				if (ownerEmail == null && found.isPresent()) {
					email = oldEmail;
					saved = this.invites.save(found.get().withTokenHash(Hashes.sha256(token)).withCreatedAt(now)
						.withExpiresAt(now.plus(INVITE_TTL))
						.withInviteeName((ownerName != null) ? ownerName : found.get().inviteeName()));
				}
				else if (ownerEmail == null) {
					return Mono.error(badField("ownerEmail", "is required when there is no pending Owner invite"));
				}
				else {
					email = EmailCodeService.normalize(ownerEmail);
					BusinessInvite fresh = newInvite(business.id(), email, BusinessRole.OWNER,
							found.map(BusinessInvite::usesSeat).orElse(true), null, token, now).withInviteeName(ownerName);
					// The pending Owner invite, and any old invite of this email (unique per Business).
					Query replaced = Query.query(Criteria.where("businessId").is(business.id()).orOperator(
							Criteria.where("businessRole").is(BusinessRole.OWNER).and("usedAt").isNull(),
							Criteria.where("emailHash").is(fresh.emailHash())));
					saved = this.transactional.transactional(this.mongo.remove(replaced, BusinessInvite.class).then(this.invites.insert(fresh)));
				}
				return saved
					.doOnNext(invite -> this.events.publishEvent(new BusinessOwnerInvitedEvent(email, invite.inviteeName(),
							business.name(), token, invite.expiresAt())))
					.map(invite -> new OwnerInviteResent(invite.expiresAt(), (oldEmail == null) ? null : mask(oldEmail), mask(email)));
			});
	}

	/**
	 * The caller (Owner or Admin) and a member of their Business they may act on: 404 if not in
	 * the Business, 409 for the Owner, 403 when an Admin acts on an Admin.
	 */
	private Mono<Tuple2<Caller, BusinessMember>> target(String userId, String targetUserId) {
		return caller(userId, BusinessRole.OWNER, BusinessRole.ADMIN)
			.flatMap(caller -> this.members.findByBusinessIdAndUserId(caller.business().id(), targetUserId)
				.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.MEMBER_NOT_FOUND)))
				.flatMap(target -> {
					if (target.businessRole() == BusinessRole.OWNER) {
						return Mono.error(new ApiException(ErrorCode.OWNER_CHANGE_NOT_ALLOWED));
					}
					if (caller.role() == BusinessRole.ADMIN && target.businessRole() == BusinessRole.ADMIN) {
						return Mono.error(new ApiException(ErrorCode.BUSINESS_ROLE_REQUIRED));
					}
					return Mono.just(Tuples.of(caller, target));
				}));
	}

	/**
	 * For device actions: like {@link #target}, except that the Owner or an Admin may act on
	 * themself.
	 */
	private Mono<Caller> deviceTarget(String userId, String targetUserId) {
		return userId.equals(targetUserId) ? caller(userId, BusinessRole.OWNER, BusinessRole.ADMIN)
				: target(userId, targetUserId).map(Tuple2::getT1);
	}

	private Mono<Void> audit(Caller caller, String action, String targetType, String targetId, String targetLabel,
			Map<String, Object> details, String reason) {
		return this.audit.record(AuditService.Entry.builder()
			.businessId(caller.business().id())
			.actorUserId(caller.member().userId())
			.action(action)
			.targetType(targetType)
			.targetId(targetId)
			.targetLabel(targetLabel)
			.details(details)
			.reason(reason)
			.build());
	}

	/** An audit event about a member, labelled with their name. */
	private Mono<Void> auditMember(Caller caller, String action, String targetUserId, Map<String, Object> details, String reason) {
		return this.users.findById(targetUserId)
			.mapNotNull(User::displayName)
			.defaultIfEmpty("")
			.flatMap(name -> audit(caller, action, "MEMBER", targetUserId, name.isEmpty() ? null : name, details, reason));
	}

	private static String roleName(BusinessRole role) {
		return (role == null) ? "MEMBER" : role.name();
	}

	/** The caller's membership and Business, requiring one of {@code roles} (none: any member). */
	/** The caller's Business when their Business role is one of {@code roles}; else 403 {@code /problems/business-role-required}. */
	public Mono<Business> businessFor(String userId, BusinessRole... roles) {
		return caller(userId, roles).map(Caller::business);
	}

	Mono<Caller> caller(String userId, BusinessRole... roles) {
		Set<BusinessRole> allowed = Set.of(roles);
		return this.members.findByUserId(userId)
			.filter(member -> allowed.isEmpty() || (member.businessRole() != null && allowed.contains(member.businessRole())))
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.BUSINESS_ROLE_REQUIRED)))
			.flatMap(member -> this.businesses.findById(member.businessId()).map(business -> new Caller(member, business)));
	}

	private Mono<BusinessResponse> toResponse(Business business, BusinessRole myRole) {
		return seats(business, this.clock.instant())
			.map(seats -> this.mapper.toResponse(business, limits(business), seats, myRole));
	}

	/** The ISO code prices use: the stored one, else (older documents) the one its country text names; null when unknown. */
	public static String countryCode(Business business) {
		return (business.countryCode() != null) ? business.countryCode() : Countries.codeFor(business.country());
	}

	/** The limits of the plan that applies ({@link #effectivePlanCode}). */
	public BusinessLimitsResponse limits(Business business) {
		return this.mapper.toLimits(this.plans.limits(effectivePlanCode(business)));
	}

	/**
	 * total: {@link PlanCatalog#seats}; used: members
	 * using a seat (suspended ones too); invited: pending invites using a seat.
	 */
	public Mono<SeatsResponse> seats(Business business, Instant now) {
		int total = this.plans.seats(business.planCode(), business.seats());
		return this.members.countByBusinessIdAndUsesSeatTrue(business.id())
			.zipWith(this.invites.findByBusinessIdAndUsedAtIsNullAndExpiresAtAfterOrderByCreatedAtAsc(business.id(), now)
				.filter(BusinessInvite::usesSeat)
				.count())
			.map(counts -> {
				int used = counts.getT1().intValue();
				int invited = counts.getT2().intValue();
				return new SeatsResponse(total, used, invited, Math.max(0, total - used - invited));
			});
	}

	/**
	 * 400 on {@code seats} when fewer than {@code planCode}'s included seats (its minimum) or than
	 * the seats in use (members and pending invites using one).
	 */
	public Mono<Void> requireMinimumSeats(Business business, String planCode, int seats) {
		return seats(business, this.clock.instant()).flatMap(found -> {
			int minimum = Math.max(this.plans.limits(planCode).includedSeats(), found.used() + found.invited());
			return (seats < minimum) ? Mono.error(badField("seats", "must be at least " + minimum)) : Mono.empty();
		});
	}

	/** 409 {@code /problems/not-enough-seats} unless one seat is free. */
	private Mono<Void> needSeat(Business business) {
		return seats(business, this.clock.instant()).flatMap(seats -> (seats.free() >= 1) ? Mono.<Void>empty()
				: Mono.error(new ApiException(ErrorCode.NOT_ENOUGH_SEATS, "No seat is free for this member.")
					.with("freeSeats", seats.free())
					.with("needed", 1)));
	}

	/** INVITED (needs a seat), RESENT (pending in this Business), or a refusal for this email. */
	private Mono<InviteResultsResponse.Result> classify(Business business, String email, Instant now) {
		Mono<Outcome> invitable = this.invites.findByBusinessIdAndEmailHash(business.id(), Hashes.sha256(email))
			.map(invite -> invite.isPending(now) ? Outcome.RESENT : Outcome.INVITED)
			.defaultIfEmpty(Outcome.INVITED);
		return this.users.findByEmail(email)
			.flatMap(user -> (user.edition() != User.Edition.BUSINESS) ? Mono.just(Outcome.EMAIL_IS_PERSONAL)
					: this.members.findByUserId(user.id()).map(_ -> Outcome.ALREADY_MEMBER).switchIfEmpty(invitable))
			.switchIfEmpty(invitable)
			.map(outcome -> new InviteResultsResponse.Result(email, outcome));
	}

	private Mono<InviteResultsResponse> send(Caller caller, BusinessRole role, List<BusinessInvite.WorkspaceGrant> grants,
			List<InviteResultsResponse.Result> results, Instant now) {
		Business business = caller.business();
		return inviterName(caller.member().userId()).defaultIfEmpty("")
			.flatMap(inviter -> Flux.fromIterable(results)
				.filter(r -> r.outcome() == Outcome.INVITED || r.outcome() == Outcome.RESENT)
				.concatMap(r -> {
					String token = Hashes.randomToken();
					BusinessInvite fresh = newInvite(business.id(), r.email(), role, role != BusinessRole.BILLING,
							caller.member().userId(), token, now).withWorkspaceRoles(grants);
					return this.invites.findByBusinessIdAndEmailHash(business.id(), fresh.emailHash())
						.map(existing -> fresh.withId(existing.id()))
						.defaultIfEmpty(fresh)
						.flatMap(this.invites::save)
						.doOnNext(saved -> this.events.publishEvent(new MemberInvitedEvent(r.email(), business.name(),
								inviter.isEmpty() ? null : inviter, role, token, saved.expiresAt(),
								grants.stream().map(BusinessInvite.WorkspaceGrant::workspaceId).toList())))
						.flatMap(saved -> audit(caller, "invite.send", "INVITE", saved.id(), mask(r.email()),
								Map.of("businessRole", roleName(role), "workspaces", grants.size()), null));
				})
				.then(Mono.just(new InviteResultsResponse(new ArrayList<>(results)))));
	}

	private BusinessInvite newInvite(String businessId, String email, BusinessRole role, boolean usesSeat, String invitedBy,
			String token, Instant now) {
		return BusinessInvite.builder()
			.id(Ids.newId())
			.businessId(businessId)
			.emailHash(Hashes.sha256(email))
			.emailEnc(this.cipher.encrypt(email))
			.businessRole(role)
			.usesSeat(usesSeat)
			.invitedBy(invitedBy)
			.tokenHash(Hashes.sha256(token))
			.createdAt(now)
			.expiresAt(now.plus(INVITE_TTL))
			.build();
	}

	private Mono<String> inviterName(String userId) {
		return (userId == null) ? Mono.empty() : this.users.findById(userId).mapNotNull(User::displayName);
	}

	private Mono<String> lastActiveDay(String userId) {
		Query latest = Query.query(Criteria.where("userId").is(userId)).with(Sort.by(Sort.Direction.DESC, "day")).limit(1);
		return this.mongo.findOne(latest, UserActivityDay.class).map(UserActivityDay::day);
	}

	static String requireText(String value, String field) {
		String trimmed = value.trim();
		if (trimmed.isEmpty()) {
			throw badField(field, "must not be blank");
		}
		return trimmed;
	}

	static ApiException badField(String field, String message) {
		return new ApiException(ErrorCode.BAD_REQUEST, "Invalid request content.")
			.with("errors", List.of(Map.of("field", field, "message", message)));
	}

	/** {@code r***@acme.example}: enough to recognise, not to harvest. */
	public static String mask(String email) {
		int at = email.indexOf('@');
		return (at <= 1) ? "***" + email.substring(Math.max(at, 0)) : email.charAt(0) + "***" + email.substring(at);
	}

}
