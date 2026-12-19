package app.dual.dual_license_server.user;

import java.time.Clock;
import java.time.Instant;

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

import app.dual.dual_license_server.auth.ConsoleTwoStepService;
import app.dual.dual_license_server.auth.EmailCodeService;
import app.dual.dual_license_server.auth.PendingSignIn;
import app.dual.dual_license_server.auth.SignUpToken;
import app.dual.dual_license_server.billing.Subscription;
import app.dual.dual_license_server.billing.SubscriptionService;
import app.dual.dual_license_server.business.BusinessMember;
import app.dual.dual_license_server.business.BusinessRole;
import app.dual.dual_license_server.business.BusinessService;
import app.dual.dual_license_server.common.exception.ApiException;
import app.dual.dual_license_server.common.exception.ErrorCode;
import app.dual.dual_license_server.device.DeviceService;
import app.dual.dual_license_server.linkedaccount.LinkedAccount;
import app.dual.dual_license_server.linkedaccount.LinkedAccountDevice;
import app.dual.dual_license_server.report.SiteFailure;
import app.dual.dual_license_server.user.event.AccountDeletedEvent;

/**
 * Account deletion, by the user with an emailed code or by Theja Admin. A Business Owner is refused
 * (409 {@code /problems/owner-must-transfer}); a member is first removed from their Business
 * (workspace linked accounts stay with the workspace). Devices, tokens and Personal data are
 * removed; the user stays as a DELETED tombstone (id, createdAt, edition, planCode) so counts hold,
 * and the email is free for a new sign-up. The account-deleted email goes to the old address.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AccountDeletionService {

	private final UserRepository users;

	private final EmailCodeService codes;

	private final BusinessService business;

	private final DeviceService devices;

	private final SubscriptionService subscriptions;

	private final ReactiveMongoTemplate mongo;

	private final TransactionalOperator transactional;

	private final ApplicationEventPublisher events;

	private final Clock clock;

	/** {@code POST /v1/me/deletion/start}: emails a code to the signed-in user's address. */
	public Mono<Void> start(String userId, String clientIp) {
		return active(userId).flatMap(user -> ownerCheck(user).then(this.codes.startDeletion(user.email(), clientIp)));
	}

	/** {@code POST /v1/me/deletion/confirm}: with a good code, deletes the account at once. */
	public Mono<Boolean> confirm(String userId, String code) {
		return active(userId).flatMap(user -> ownerCheck(user).then(this.codes.verifyDeletion(user.email(), code)).then(delete(user)));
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
			.then(this.devices.revokeAll(userId))
			.then(this.transactional.transactional(data))
			.then(Mono.fromRunnable(() -> {
				if (email != null) {
					this.events.publishEvent(new AccountDeletedEvent(email, displayName, now, storeActive));
				}
			}))
			.thenReturn(storeActive));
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
