package app.dual.dual_license_server.user;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.auth.AppleTokenService;
import app.dual.dual_license_server.auth.ConsoleTwoStepService;
import app.dual.dual_license_server.auth.EmailCodeService;
import app.dual.dual_license_server.auth.PendingSignIn;
import app.dual.dual_license_server.auth.SignInBudget;
import app.dual.dual_license_server.auth.SignUpToken;
import app.dual.dual_license_server.billing.BillingEventRedactor;
import app.dual.dual_license_server.billing.Plan;
import app.dual.dual_license_server.billing.PlanCatalog;
import app.dual.dual_license_server.billing.Subscription;
import app.dual.dual_license_server.billing.SubscriptionService;
import app.dual.dual_license_server.business.AuditService;
import app.dual.dual_license_server.business.BusinessMember;
import app.dual.dual_license_server.business.BusinessRole;
import app.dual.dual_license_server.business.BusinessService;
import app.dual.dual_license_server.common.Hashes;
import app.dual.dual_license_server.common.exception.ApiException;
import app.dual.dual_license_server.common.exception.ErrorCode;
import app.dual.dual_license_server.common.ratelimit.RateLimiter;
import app.dual.dual_license_server.device.Device;
import app.dual.dual_license_server.device.DeviceService;
import app.dual.dual_license_server.linkedaccount.LinkedAccount;
import app.dual.dual_license_server.linkedaccount.LinkedAccountDevice;
import app.dual.dual_license_server.linkedaccount.LinkedAccountRepository;
import app.dual.dual_license_server.report.SiteFailure;
import app.dual.dual_license_server.user.dto.response.AccountDeletionSummaryResponse;
import app.dual.dual_license_server.user.dto.response.AccountDeletionVerifyResponse;
import app.dual.dual_license_server.user.event.AccountDeletedEvent;
import app.dual.dual_license_server.user.mapper.UserMapper;

/**
 * Account deletion, by the user with an emailed code or by Theja Admin. A Business Owner is refused
 * (409 {@code /problems/owner-must-transfer}); a member is first removed from their Business
 * (workspace linked accounts stay with the workspace). Devices, tokens and Personal data are
 * removed; the user stays as a DELETED tombstone (id, createdAt, edition, planCode) so counts hold,
 * and the email is free for a new sign-up. The account-deleted email goes to the old address.
 * {@link #cleanUp} later removes what is left of the person, then the tombstone and its devices.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AccountDeletionService {

	static final Duration DELETION_TOKEN_TTL = Duration.ofMinutes(10);

	private final UserRepository users;

	private final EmailCodeService codes;

	private final BusinessService business;

	private final DeviceService devices;

	private final SubscriptionService subscriptions;

	private final PlanCatalog plans;

	private final LinkedAccountRepository linkedAccounts;

	private final RateLimiter rateLimiter;

	private final UserMapper mapper;

	private final ReactiveMongoTemplate mongo;

	private final TransactionalOperator transactional;

	private final ApplicationEventPublisher events;

	private final Clock clock;

	private final RetentionProperties retention;

	private final BillingEventRedactor billingEvents;

	private final AuditService audit;

	private final AppleTokenService appleTokens;

	/**
	 * {@code POST /v1/me/deletion/start}: emails a code to the signed-in user's address. True when
	 * {@link #confirm} needs an Apple authorization code to revoke Sign in with Apple.
	 */
	public Mono<Boolean> start(String userId, String clientIp) {
		return active(userId).flatMap(user -> ownerCheck(user).then(this.codes.startDeletion(user.email(), clientIp)))
			.then(Mono.defer(() -> this.appleTokens.needsAuthorization(userId)));
	}

	/** {@code POST /v1/me/deletion/confirm}: with a good code, deletes the account at once. */
	public Mono<Boolean> confirm(String userId, String code, String appleCode, String clientIp) {
		return active(userId).flatMap(user -> ownerCheck(user)
			.then(this.codes.verifyDeletion(user.email(), code, clientIp))
			.then(this.appleTokens.saveBeforeDeletion(userId, appleCode))
			.then(delete(user)));
	}

	/** {@code POST /v1/account-deletion/start}: always completes the same way; only an active account gets a code. */
	public Mono<Void> startByEmail(String email, String clientIp) {
		return this.codes.startDeletion(email, clientIp, this.users.findByEmail(EmailCodeService.normalize(email))
			.map(User::isActive)
			.defaultIfEmpty(false));
	}

	/**
	 * {@code POST /v1/account-deletion/verify}: with a good code, a single-use token for
	 * {@link #confirmByToken} and what will be deleted. The Owner check comes after the code, so only
	 * the mailbox's owner learns about the account.
	 */
	public Mono<AccountDeletionVerifyResponse> verifyByEmail(String email, String code, String clientIp) {
		SignInBudget budget = SignInBudget.CODE_CHECK;
		return this.rateLimiter.check(budget.keyPrefix + clientIp, budget.perHour, SignInBudget.WINDOW)
			.then(this.codes.verifyDeletion(email, code))
			.then(this.users.findByEmail(EmailCodeService.normalize(email)))
			.filter(User::isActive)
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.INVALID_CODE)))
			.flatMap(user -> ownerCheck(user).then(summary(user)).flatMap(summary -> {
				String value = Hashes.randomToken();
				Instant expiresAt = this.clock.instant().plus(DELETION_TOKEN_TTL);
				return this.mongo.insert(new AccountDeletionToken(Hashes.sha256(value), user.id(), expiresAt))
					.thenReturn(new AccountDeletionVerifyResponse(value, expiresAt, summary));
			}));
	}

	/** {@code POST /v1/account-deletion/confirm}: uses the token up, then deletes like {@link #confirm}. */
	public Mono<Boolean> confirmByToken(String deletionToken) {
		// Found and removed in one step, so two requests at once can't both pass; the TTL index can run late.
		Query live = Query.query(Criteria.where("_id").is(Hashes.sha256(deletionToken)).and("expiresAt").gt(this.clock.instant()));
		return this.mongo.findAndRemove(live, AccountDeletionToken.class)
			.flatMap(token -> this.users.findById(token.userId()))
			.filter(User::isActive)
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.INVALID_DELETION_TOKEN)))
			.flatMap(user -> ownerCheck(user).then(delete(user)));
	}

	private Mono<AccountDeletionSummaryResponse> summary(User user) {
		return Mono.zip(this.subscriptions.givingPlan(user).map(Optional::of).defaultIfEmpty(Optional.empty()),
				this.linkedAccounts.countByUserIdAndDeletedAtIsNull(user.id()), this.devices.countAppDevices(user.id()))
			.map(tuple -> this.mapper.toDeletionSummary(user, this.plans.canonicalCode(user.planCode()),
					this.plans.plan(user.planCode()).map(Plan::name).orElse(null), tuple.getT1().orElse(null), tuple.getT2(),
					tuple.getT3()));
	}

	/**
	 * Deletes {@code user} (also used by Theja Admin, which checks and audits). True when an App
	 * Store or Google Play subscription still renews: the stores can't be cancelled from here, so
	 * the delete goes ahead and the answer and email tell the user to cancel it there.
	 */
	public Mono<Boolean> delete(User user) {
		String userId = user.id();
		String email = user.email();
		String displayName = user.displayName();
		Instant now = this.clock.instant();
		Mono<Void> leaveBusiness = this.mongo.findOne(Query.query(Criteria.where("userId").is(userId)), BusinessMember.class)
			.flatMap(member -> (member.businessRole() == BusinessRole.OWNER) ? Mono.error(new ApiException(ErrorCode.OWNER_MUST_TRANSFER))
					: this.business.removeMember(member));
		Query byUser = Query.query(Criteria.where("userId").is(userId));
		Mono<Void> data = this.mongo.remove(byUser, LinkedAccount.class)
			.then(this.mongo.remove(byUser, LinkedAccountDevice.class))
			.then(this.appleTokens.queueRevocations(List.of(userId)))
			.then(this.mongo.remove(byUser, Identity.class))
			.then(this.mongo.remove(byUser, PendingSignIn.class))
			.then(this.mongo.remove(byUser, UserActivityDay.class))
			.then((email == null) ? Mono.empty() : this.mongo.remove(Query.query(Criteria.where("email").is(email)), SignUpToken.class))
			.then(this.mongo.updateMulti(byUser, new Update().set("userId", null), SiteFailure.class))
			// Re-read: removing a member changed the user (status, businessId).
			.then(this.users.findById(userId))
			.flatMap(current -> this.users.save(ConsoleTwoStepService.clear(current).withStatus(User.Status.DELETED)
				.withDeletedAt(now)
				.withEmail(null)
				.withDisplayName(null)
				.withLastSignInAt(null)
				.withBusinessId(null)))
			.then();
		return this.subscriptions.storeSubscriptionRenews(userId).flatMap(storeActive -> leaveBusiness
			// Stop Razorpay charging at once; never fails (a failed cancel is retried hourly).
			.then(this.subscriptions.cancelForDeletion(Subscription.OwnerType.USER, userId))
			.then(this.devices.revokeAll(userId, Device.RevokedReason.ACCOUNT_DELETED))
			.then(this.transactional.transactional(data))
			.then(Mono.fromRunnable(() -> {
				if (email != null) {
					this.events.publishEvent(new AccountDeletedEvent(email, displayName, now, storeActive));
				}
			}))
			// Last, so waiting for Apple holds nothing back; never fails (retried hourly).
			.then(this.appleTokens.revokeQueued(List.of(userId)))
			.thenReturn(storeActive));
	}

	/** Daily: {@link #redactDeleted} before {@link #purgeExpired}, which skips accounts not redacted yet. */
	public Mono<Void> cleanUp() {
		return redactDeleted().then(purgeExpired());
	}

	/**
	 * Removes the name, email and phone from the billing events and audit entries of accounts
	 * deleted more than {@code app.retention.redact-after-days} ago. Later runs only look at billing
	 * events received since the last one (a late refund, a store subscription still renewing). One
	 * that fails is logged and tried again the next day.
	 */
	private Mono<Void> redactDeleted() {
		// Taken before reading, so an event that arrives during the run is covered by the next one.
		Instant now = this.clock.instant();
		Instant before = now.minus(Duration.ofDays(this.retention.redactAfterDays()));
		Query due = Query.query(Criteria.where("status").is(User.Status.DELETED).and("deletedAt").lt(before));
		return this.mongo.find(due, User.class)
			.concatMap(user -> this.billingEvents.redact(user)
				.then((user.redactedAt() == null) ? this.audit.redactUser(user.id()) : Mono.empty())
				.then(this.mongo.updateFirst(Query.query(Criteria.where("_id").is(user.id())),
						new Update().set("redactedAt", now), User.class))
				.then()
				.onErrorResume(error -> {
					log.warn("Could not redact deleted user {}; trying again tomorrow: {}", user.id(), error.toString());
					return Mono.empty();
				}))
			.then();
	}

	/**
	 * Removes the devices, then the tombstone, of accounts deleted more than
	 * {@code app.retention.deleted-account-days} ago. Devices go first, so after a failure the next
	 * run finds the user again. Payments, subscriptions and refunds stay, with the user's id.
	 */
	private Mono<Void> purgeExpired() {
		Instant before = this.clock.instant().minus(Duration.ofDays(this.retention.deletedAccountDays()));
		Query expired = Query.query(Criteria.where("status").is(User.Status.DELETED).and("deletedAt").lt(before)
			.and("redactedAt").ne(null));
		return this.mongo.find(expired, User.class)
			.concatMap(user -> this.mongo.remove(Query.query(Criteria.where("userId").is(user.id())), Device.class)
				.then(this.mongo.remove(user)))
			.count()
			.doOnNext(purged -> log.info("Removed {} accounts deleted before {}", purged, before))
			.then();
	}

	private Mono<User> active(String userId) {
		return this.users.findById(userId)
			.filter(User::isActive)
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.ACCOUNT_DISABLED)));
	}

	/** 409 {@code /problems/owner-must-transfer} for a Business Owner. */
	public Mono<Void> ownerCheck(User user) {
		return this.mongo.exists(Query.query(Criteria.where("userId").is(user.id()).and("businessRole").is(BusinessRole.OWNER)),
				BusinessMember.class)
			.flatMap(owner -> owner ? Mono.error(new ApiException(ErrorCode.OWNER_MUST_TRANSFER)) : Mono.<Void>empty());
	}

}
