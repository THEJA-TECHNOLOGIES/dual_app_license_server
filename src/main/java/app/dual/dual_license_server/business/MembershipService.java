package app.dual.dual_license_server.business;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import lombok.RequiredArgsConstructor;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.billing.PlanCatalog;
import app.dual.dual_license_server.business.dto.response.BusinessSummaryResponse;
import app.dual.dual_license_server.business.mapper.BusinessMapper;
import app.dual.dual_license_server.common.Hashes;
import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.common.exception.ApiException;
import app.dual.dual_license_server.common.exception.ErrorCode;
import app.dual.dual_license_server.user.User;
import app.dual.dual_license_server.user.UserRepository;

/**
 * What sign-in needs to know about Business membership: joining by invite, re-activating a
 * removed member, refusing suspended members and Businesses, and console eligibility. Uses
 * repositories only (not {@code UserService}), so the user and auth services can depend on it.
 */
@Service
@RequiredArgsConstructor
public class MembershipService {

	private static final Set<BusinessRole> CONSOLE_ROLES = Set.of(BusinessRole.OWNER, BusinessRole.ADMIN, BusinessRole.BILLING);

	private final BusinessRepository businesses;

	private final BusinessMemberRepository members;

	private final BusinessInviteRepository invites;

	private final WorkspaceRepository workspaces;

	private final WorkspaceMemberRepository workspaceMembers;

	private final UserRepository users;

	private final ReactiveMongoTemplate mongo;

	private final TransactionalOperator transactional;

	private final BusinessMapper mapper;

	private final AuditService audit;

	private final PlanCatalog plans;

	private final Clock clock;

	/** A pending invite and its Business, for a user about to join. */
	public record Join(BusinessInvite invite, Business business) {
	}

	/** The caller's Business, role and whether they may use Dual App; the first two null for a Personal user. */
	public record Access(String businessId, BusinessRole businessRole, boolean usesSeat) {

		static final Access PERSONAL = new Access(null, null, true);

	}

	/**
	 * The newest pending invite for {@code email}, or empty. 410 {@code /problems/invite-expired}
	 * when {@code inviteToken} names an expired invite for this email; 403
	 * {@code /problems/business-suspended} when the inviting Business is suspended.
	 */
	public Mono<Join> prepareJoin(String email, String inviteToken) {
		Instant now = this.clock.instant();
		String emailHash = Hashes.sha256(email);
		Mono<Void> expiredToken = (inviteToken == null || inviteToken.isBlank()) ? Mono.empty()
				: this.invites.findByTokenHash(Hashes.sha256(inviteToken))
					.filter(invite -> invite.emailHash().equals(emailHash) && invite.usedAt() == null
							&& !invite.expiresAt().isAfter(now))
					.flatMap(_ -> Mono.error(new ApiException(ErrorCode.INVITE_EXPIRED)));
		return expiredToken
			.then(this.invites.findByEmailHashAndUsedAtIsNullAndExpiresAtAfterOrderByCreatedAtDesc(emailHash, now).next())
			.flatMap(invite -> this.businesses.findById(invite.businessId())
				.flatMap(business -> switch (business.status()) {
					case DELETED -> Mono.<Join>error(new ApiException(ErrorCode.BUSINESS_DELETED));
					case SUSPENDED -> Mono.<Join>error(new ApiException(ErrorCode.BUSINESS_SUSPENDED));
					default -> Mono.just(new Join(invite, business));
				}));
	}

	/** The name given for {@code email} in its newest pending invite (Owner invites), or empty. */
	public Mono<String> inviteeName(String email) {
		return this.invites
			.findByEmailHashAndUsedAtIsNullAndExpiresAtAfterOrderByCreatedAtDesc(Hashes.sha256(email), this.clock.instant())
			.next()
			.mapNotNull(BusinessInvite::inviteeName);
	}

	/** The newest pending invite {@code email} could join with now, or empty. */
	public Mono<Join> joinable(String email) {
		return prepareJoin(email, null)
			// A suspended or deleted Business can't be joined, so there is nothing to offer.
			.onErrorResume(ApiException.class, _ -> Mono.empty());
	}

	/** True when {@code email} has a Business account (a removed member's included) or a pending Business invite. */
	public Mono<Boolean> isBusinessEmail(String email) {
		return this.users.findByEmail(email)
			.filter(user -> user.edition() == User.Edition.BUSINESS)
			.hasElement()
			.flatMap(business -> business ? Mono.just(true) : this.invites
				.findByEmailHashAndUsedAtIsNullAndExpiresAtAfterOrderByCreatedAtDesc(Hashes.sha256(email), this.clock.instant())
				.hasElements());
	}

	/** The user as a member of the joining Business (not saved). */
	public static User asMember(User user, Join join) {
		return user.withEdition(User.Edition.BUSINESS)
			.withBusinessId(join.business().id())
			.withPlanCode(BusinessService.effectivePlanCode(join.business()));
	}

	/**
	 * Adds the member row and the invite's workspace roles (skipping workspaces archived or gone
	 * meanwhile), uses up the invite and, for an OWNER invite, records the Owner. Call inside the
	 * transaction that saved the user.
	 */
	public Mono<User> completeJoin(Join join, User user) {
		Instant now = this.clock.instant();
		BusinessInvite invite = join.invite();
		BusinessMember member = BusinessMember.builder()
			.id(Ids.newId())
			.businessId(invite.businessId())
			.userId(user.id())
			.businessRole(invite.businessRole())
			.usesSeat(invite.usesSeat())
			.status(BusinessMember.Status.ACTIVE)
			.invitedBy(invite.invitedBy())
			.joinedAt(now)
			.accessChangedAt(now)
			.build();
		Query unused = Query.query(Criteria.where("_id").is(invite.id()).and("usedAt").isNull());
		Mono<Void> owner = (invite.businessRole() == BusinessRole.OWNER)
				? this.mongo.updateFirst(Query.query(Criteria.where("_id").is(invite.businessId())),
						new Update().set("ownerUserId", user.id()).set("updatedAt", now), Business.class).then()
				: Mono.empty();
		Mono<Void> roles = Flux.fromIterable((invite.workspaceRoles() == null) ? List.<BusinessInvite.WorkspaceGrant>of() : invite.workspaceRoles())
			.concatMap(grant -> this.workspaces.findById(grant.workspaceId())
				.filter(w -> w.businessId().equals(invite.businessId()) && w.archivedAt() == null)
				.flatMap(w -> this.workspaceMembers.insert(WorkspaceMember.builder()
					.id(Ids.newId())
					.workspaceId(w.id())
					.businessId(w.businessId())
					.userId(user.id())
					.role(grant.role())
					.addedBy(invite.invitedBy())
					.addedAt(now)
					.build())))
			.then();
		return this.members.insert(member)
			.then(roles)
			.then(this.mongo.findAndModify(unused, new Update().set("usedAt", now).unset("inviteeName"), FindAndModifyOptions.options().returnNew(true),
					BusinessInvite.class))
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.INVITE_NOT_FOUND)))
			.then(owner)
			.then(this.audit.record(AuditService.Entry.builder()
				.businessId(invite.businessId())
				.actorUserId(user.id())
				.action("member.join")
				.targetType("MEMBER")
				.targetId(user.id())
				.targetLabel(user.displayName())
				.details(Map.of("businessRole", (invite.businessRole() == null) ? "MEMBER" : invite.businessRole().name()))
				.build()))
			.thenReturn(user);
	}

	/**
	 * A removed member (disabled, no Business) with a pending invite: re-activates the same user
	 * as a member of the inviting Business. Anyone else stays refused (403
	 * {@code /problems/account-disabled}).
	 */
	public Mono<User> rejoin(User user, String inviteToken) {
		ApiException disabled = new ApiException(ErrorCode.ACCOUNT_DISABLED);
		if (!isRemovedMember(user)) {
			return Mono.error(disabled);
		}
		return this.members.findByUserId(user.id())
			.flatMap(_ -> Mono.<User>error(disabled))
			.switchIfEmpty(Mono.defer(() -> prepareJoin(user.email(), inviteToken)
				.switchIfEmpty(Mono.error(disabled))
				.flatMap(join -> this.transactional.transactional(
						this.users.save(asMember(user, join).withStatus(User.Status.ACTIVE)).flatMap(saved -> completeJoin(join, saved))))));
	}

	/** True when {@code email} belongs to a removed member who has a pending invite. */
	public Mono<Boolean> canRejoin(String email) {
		return this.users.findByEmail(email)
			.filter(MembershipService::isRemovedMember)
			.flatMap(user -> this.members.findByUserId(user.id()).hasElement())
			.filter(member -> !member)
			.flatMap(_ -> this.invites
				.findByEmailHashAndUsedAtIsNullAndExpiresAtAfterOrderByCreatedAtDesc(Hashes.sha256(email), this.clock.instant())
				.hasElements())
			.defaultIfEmpty(false);
	}

	/**
	 * The user's Business access; 403 {@code /problems/business-suspended} or
	 * {@code /problems/member-suspended} (with {@code reason}) when refused.
	 */
	public Mono<Access> check(User user) {
		if (user.businessId() == null) {
			return Mono.just(Access.PERSONAL);
		}
		return this.members.findByUserId(user.id())
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.ACCOUNT_DISABLED)))
			.flatMap(member -> this.businesses.findById(member.businessId())
				.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.ACCOUNT_DISABLED)))
				.flatMap(business -> refusal(business, member).then(Mono.just(new Access(business.id(), member.businessRole(), member.usesSeat())))));
	}

	/**
	 * Dual App needs a seat: a Billing member is 403 {@code /problems/console-only}, any other member
	 * without one 403 {@code /problems/no-seat}. Personal users always pass.
	 */
	public static Mono<Void> requireSeat(Access access) {
		if (access.businessRole() == BusinessRole.BILLING) {
			return Mono.error(new ApiException(ErrorCode.CONSOLE_ONLY));
		}
		return access.usesSeat() ? Mono.empty() : Mono.error(new ApiException(ErrorCode.NO_SEAT));
	}

	/**
	 * Console sign-in is for active Owner, Admin and Billing members and managers of a
	 * non-archived workspace: everyone else, unknown emails included, gets 403
	 * {@code /problems/not-business-admin}.
	 */
	public Mono<Void> consoleCheck(String email) {
		return this.users.findByEmail(email)
			.filter(User::isActive)
			.flatMap(user -> this.members.findByUserId(user.id()))
			.filterWhen(member -> (member.businessRole() != null && CONSOLE_ROLES.contains(member.businessRole()))
					? Mono.just(true) : managesLiveWorkspace(member))
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.NOT_BUSINESS_ADMIN)))
			.flatMap(member -> this.businesses.findById(member.businessId()).flatMap(business -> refusal(business, member)));
	}

	/**
	 * Console sign-up: the email's newest pending invite must grant console access (see
	 * {@link #grantsConsole}) and, when {@code inviteToken} is given, be that token's invite; the
	 * email must have no user, unless it is a re-invited removed member. Everything else is 403
	 * {@code /problems/not-business-admin}, the same as an unknown email at console sign-in.
	 */
	public Mono<Void> consoleJoinCheck(String email, String inviteToken) {
		Instant now = this.clock.instant();
		Mono<Boolean> invited = this.invites
			.findByEmailHashAndUsedAtIsNullAndExpiresAtAfterOrderByCreatedAtDesc(Hashes.sha256(email), now)
			.next()
			.filter(invite -> inviteToken == null || invite.tokenHash().equals(Hashes.sha256(inviteToken)))
			.flatMap(this::grantsConsole)
			.defaultIfEmpty(false);
		Mono<Boolean> mayJoin = this.users.findByEmail(email).flatMap(_ -> canRejoin(email)).defaultIfEmpty(true);
		return invited.zipWith(mayJoin)
			.filter(both -> both.getT1() && both.getT2())
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.NOT_BUSINESS_ADMIN)))
			.then();
	}

	/**
	 * True when joining with this invite gives console access: role OWNER, ADMIN or BILLING, or
	 * MANAGER of a non-archived workspace.
	 */
	private Mono<Boolean> grantsConsole(BusinessInvite invite) {
		if (invite.businessRole() != null && CONSOLE_ROLES.contains(invite.businessRole())) {
			return Mono.just(true);
		}
		return Flux.fromIterable((invite.workspaceRoles() == null) ? List.<BusinessInvite.WorkspaceGrant>of() : invite.workspaceRoles())
			.filter(grant -> grant.role() == WorkspaceRole.MANAGER)
			.concatMap(grant -> this.workspaces.findById(grant.workspaceId()))
			.filter(w -> w.businessId().equals(invite.businessId()) && w.archivedAt() == null)
			.hasElements();
	}

	private Mono<Boolean> managesLiveWorkspace(BusinessMember member) {
		return this.workspaceMembers.findByUserId(member.userId())
			.filter(role -> role.role() == WorkspaceRole.MANAGER)
			.concatMap(role -> this.workspaces.findById(role.workspaceId()))
			.filter(w -> w.businessId().equals(member.businessId()) && w.archivedAt() == null)
			.hasElements();
	}

	/** The member's Business policy as it applies now ({@link Business#effectivePolicy}); empty for a Personal user. */
	public Mono<Business.Policy> policy(String userId) {
		return this.members.findByUserId(userId)
			.flatMap(member -> this.businesses.findById(member.businessId()))
			.map(business -> business.effectivePolicy(planAllowsAppLock(business)));
	}

	/** {@code /v1/me}'s {@code business}; empty for a Personal user. */
	public Mono<BusinessSummaryResponse> summary(User user) {
		if (user.businessId() == null) {
			return Mono.empty();
		}
		return this.members.findByUserId(user.id())
			.flatMap(member -> this.businesses.findById(member.businessId()).map(business -> this.mapper.toSummary(business, member, planAllowsAppLock(business))));
	}

	/** Whether the plan that applies to the Business has App Lock. */
	private boolean planAllowsAppLock(Business business) {
		return this.plans.limits(BusinessService.effectivePlanCode(business)).appLock();
	}

	private static Mono<Void> refusal(Business business, BusinessMember member) {
		if (business.status() == Business.Status.DELETED) {
			return Mono.error(new ApiException(ErrorCode.BUSINESS_DELETED));
		}
		if (business.status() == Business.Status.SUSPENDED) {
			return Mono.error(withReason(new ApiException(ErrorCode.BUSINESS_SUSPENDED), business.suspendedReason()));
		}
		if (member.status() == BusinessMember.Status.SUSPENDED) {
			return Mono.error(withReason(new ApiException(ErrorCode.MEMBER_SUSPENDED), member.suspendedReason()));
		}
		return Mono.empty();
	}

	private static ApiException withReason(ApiException error, String reason) {
		return (reason == null) ? error : error.with("reason", reason);
	}

	private static boolean isRemovedMember(User user) {
		return !user.isActive() && user.edition() == User.Edition.BUSINESS && user.businessId() == null;
	}

}
