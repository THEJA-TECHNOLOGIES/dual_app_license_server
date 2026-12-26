package app.dual.dual_license_server.notification;

import java.time.Clock;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.List;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import reactor.core.publisher.Mono;
import reactor.util.function.Tuple2;
import reactor.util.function.Tuples;

import app.dual.dual_license_server.admin.event.StaffInvitedEvent;
import app.dual.dual_license_server.admin.event.StaffTotpResetEvent;
import app.dual.dual_license_server.billing.BillingPeriod;
import app.dual.dual_license_server.billing.Payment;
import app.dual.dual_license_server.billing.Plan;
import app.dual.dual_license_server.billing.PlanCatalog;
import app.dual.dual_license_server.billing.PlanPrice;
import app.dual.dual_license_server.billing.Refund;
import app.dual.dual_license_server.billing.Subscription;
import app.dual.dual_license_server.billing.event.BillingEmailEvent;
import app.dual.dual_license_server.billing.event.RefundProcessedEvent;
import app.dual.dual_license_server.billing.event.RefundRequestedEvent;
import app.dual.dual_license_server.business.Business;
import app.dual.dual_license_server.business.BusinessService;
import app.dual.dual_license_server.business.Workspace;
import app.dual.dual_license_server.business.WorkspaceRepository;
import app.dual.dual_license_server.common.PlanProperties;
import app.dual.dual_license_server.common.security.SignedOutForSafetyEvent;
import app.dual.dual_license_server.device.DeviceRepository;
import app.dual.dual_license_server.device.DeviceService;
import app.dual.dual_license_server.business.event.BusinessDeletionCancelledEvent;
import app.dual.dual_license_server.business.event.BusinessDeletionRequestedEvent;
import app.dual.dual_license_server.business.event.BusinessOwnerInvitedEvent;
import app.dual.dual_license_server.business.event.MemberInvitedEvent;
import app.dual.dual_license_server.device.event.DeviceAddedEvent;
import app.dual.dual_license_server.linkedaccount.LinkedAccount;
import app.dual.dual_license_server.user.User;
import app.dual.dual_license_server.user.UserActivityDay;
import app.dual.dual_license_server.user.UserService;
import app.dual.dual_license_server.user.event.AccountDeletedEvent;
import app.dual.dual_license_server.user.event.UserSignedUpEvent;

/**
 * Emails sent when events happen (welcome, new device, invites, signed out for safety, account
 * deleted); values the events don't carry are looked up here. (Sign-in codes are not events:
 * {@code EmailCodeService} sends them within the request, so a failure reaches the caller.) An event published inside a transaction (with
 * {@code TransactionalEventPublisher}) is handled only after commit and dropped on rollback;
 * one published outside a transaction is handled at once ({@code fallbackExecution}). Sending is
 * subscribed here and not awaited, so it never blocks or fails the request; errors are logged.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class EmailNotificationListener {

	private final EmailSender sender;

	private final UserService users;

	private final DeviceService devices;

	private final DeviceRepository deviceRepository;

	private final WorkspaceRepository workspaces;

	private final PlanCatalog plans;

	private final Clock clock;

	private final MailProperties mail;

	private final ReactiveMongoTemplate mongo;

	/** Who a billing email goes to: the user, or the Business's billing email (else its Owner). */
	private record Recipient(String email, String displayName, String manageUrl) {
	}

	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
	void onUserSignedUp(UserSignedUpEvent event) {
		if (event.email() != null) {
			send("welcome", this.users.findById(event.userId())
				.mapNotNull(User::displayName)
				.defaultIfEmpty("")
				.flatMap(name -> this.sender.sendWelcome(event.email(), name)));
		}
	}

	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
	void onDeviceAdded(DeviceAddedEvent event) {
		send("new device", this.users.findById(event.userId())
			.filter(user -> user.email() != null)
			.flatMap(user -> this.devices.countAppDevices(user.id())
				.zipWith(this.devices.deviceLimit(user.id(), user.planCode()))
				.flatMap(counts -> this.sender.sendNewDeviceAlert(user.email(), user.displayName(), event.platform(), event.model(),
						counts.getT1(), counts.getT2(), this.clock.instant()))));
	}

	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
	void onBusinessOwnerInvited(BusinessOwnerInvitedEvent event) {
		int included = this.plans.limits(event.planCode()).includedSeats();
		send("owner invite", this.sender.sendOwnerInvite(event.email(), event.ownerName(), event.businessName(), event.planCode(),
				(included > 0) ? included : event.seats(), event.token(), event.expiresAt()));
	}

	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
	void onMemberInvited(MemberInvitedEvent event) {
		List<String> ids = (event.workspaceIds() == null) ? List.of() : event.workspaceIds();
		send("member invite", this.workspaces.findAllById(ids)
			.map(Workspace::name)
			.collectList()
			.flatMap(names -> this.sender.sendBusinessInvite(event.email(), event.businessName(), event.inviterName(),
					event.businessRole(), names, event.token(), event.expiresAt())));
	}

	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
	void onStaffInvited(StaffInvitedEvent event) {
		send("staff invite", this.sender.sendStaffInvite(event.email(), event.name(), event.role(), event.inviterName(), event.consoleUrl()));
	}

	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
	void onSignedOutForSafety(SignedOutForSafetyEvent event) {
		send("signed out for safety", this.users.findById(event.userId())
			.filter(user -> user.email() != null)
			.flatMap(user -> this.deviceRepository.findById(event.deviceId())
				.flatMap(device -> this.sender.sendSignedOutForSafety(user.email(), user.displayName(), device.platform(),
						device.model(), event.revokedAt()))));
	}

	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
	void onAccountDeleted(AccountDeletedEvent event) {
		send("account deleted", this.sender.sendAccountDeleted(event.email(), event.displayName(), event.deletedAt(),
				event.storeSubscriptionActive()));
	}

	/** Tells Theja support; skipped when {@code app.mail.support-email} is empty. */
	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
	void onBusinessDeletionRequested(BusinessDeletionRequestedEvent event) {
		if (StringUtils.hasText(this.mail.supportEmail())) {
			send("deletion request", this.sender.sendDeletionRequest(this.mail.supportEmail(), event.businessName(), event.businessId(),
					event.reason(), event.requestedAt()));
		}
	}

	/** Tells Theja support; skipped when {@code app.mail.support-email} is empty. */
	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
	void onBusinessDeletionCancelled(BusinessDeletionCancelledEvent event) {
		if (StringUtils.hasText(this.mail.supportEmail())) {
			send("deletion cancelled", this.sender.sendDeletionCancelled(this.mail.supportEmail(), event.businessName(),
					event.businessId(), event.cancelledAt()));
		}
	}

	/** Billing emails (none for cancels caused by a deletion: those publish no event). */
	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
	void onBilling(BillingEmailEvent event) {
		send(event.kind().name().toLowerCase(), this.mongo.findById(event.subscriptionId(), Subscription.class)
			.flatMap(sub -> recipient(sub).flatMap(to -> billingEmail(event, sub, to))));
	}

	/** The payer of a refund: as every billing email, the Business's billing email (else its Owner) or the user. */
	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
	void onRefundProcessed(RefundProcessedEvent event) {
		send("refund processed", this.mongo.findById(event.refundId(), Refund.class)
			.flatMap(refund -> this.mongo.findById(refund.paymentId(), Payment.class)
				.flatMap(payment -> this.mongo.findById(payment.subscriptionId(), Subscription.class)
					.flatMap(sub -> recipient(sub).zipWith(currentPlan(sub)))
					.flatMap(found -> this.sender.sendRefundProcessed(found.getT1().email(), found.getT1().displayName(), refund.amount(),
							refund.currency(), payment.method(), refund.razorpayRefundId(),
							(payment.razorpayInvoiceId() != null) ? payment.razorpayInvoiceId() : payment.razorpayPaymentId(),
							refund.processedAt(), planName(found.getT2()))))));
	}

	private Mono<String> currentPlan(Subscription sub) {
		return (sub.ownerType() == Subscription.OwnerType.USER) ? this.users.findById(sub.ownerId()).map(User::planCode)
				: this.mongo.findById(sub.ownerId(), Business.class).map(Business::planCode);
	}

	/** Tells Theja support (the request is refused earlier when no support email is set). */
	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
	void onRefundRequested(RefundRequestedEvent event) {
		Payment payment = event.payment();
		send("refund request", this.sender.sendRefundRequest(this.mail.supportEmail(), event.businessName(), event.businessId(),
				event.requester(), payment.amount(), payment.currency(), payment.paidAt(), payment.razorpayPaymentId(),
				payment.razorpayInvoiceId(), event.reason()));
	}

	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
	void onStaffTotpReset(StaffTotpResetEvent event) {
		send("staff authenticator reset", this.sender.sendStaffTotpReset(event.email(), event.name(), event.resetBy(), event.resetAt()));
	}

	private Mono<Void> billingEmail(BillingEmailEvent event, Subscription sub, Recipient to) {
		String planName = planName(sub.planCode());
		boolean yearly = sub.period() == BillingPeriod.YEARLY;
		PlanProperties.Plan limits = this.plans.limits(sub.planCode());
		return switch (event.kind()) {
			case PLAN_ACTIVATED -> charge(sub).flatMap(price -> this.sender.sendPlanActivated(to.email(), to.displayName(), planName,
					price.amount(), price.currency(), price.billedVia(), yearly, limits.maxLinkedAccounts(), limits.maxDevices(),
					sub.currentPeriodEnd(), to.manageUrl()));
			case PLAN_CHANGED -> charge(sub).flatMap(price -> this.sender.sendPlanChanged(to.email(), to.displayName(),
					planName(event.previousPlanCode()), this.plans.limits(event.previousPlanCode()).maxLinkedAccounts(), planName,
					limits.maxLinkedAccounts(), limits.maxDevices(), price.amount(), price.currency(), price.billedVia(), yearly,
					sub.currentPeriodEnd()));
			case PAYMENT_RECEIPT -> this.mongo.findById(event.paymentId(), Payment.class)
				.zipWith(pricePeriod(sub))
				.flatMap(found -> this.sender.sendPaymentReceipt(to.email(), to.displayName(), planName,
						found.getT2() == BillingPeriod.YEARLY, found.getT1().amount(), found.getT1().currency(), found.getT1().paidAt(),
						periodStart(sub), sub.currentPeriodEnd(), found.getT1().method(),
						(found.getT1().razorpayInvoiceId() != null) ? found.getT1().razorpayInvoiceId()
								: found.getT1().razorpayPaymentId(),
						to.manageUrl()));
			case PAYMENT_FAILED -> total(sub).flatMap(price -> this.sender.sendPaymentFailed(to.email(), to.displayName(), planName,
					price.getT1(), price.getT2(), event.nextChargeAt(), event.halted(), to.manageUrl()));
			case SUBSCRIPTION_CANCELLED -> this.sender.sendSubscriptionCancelled(to.email(), to.displayName(), planName,
					sub.currentPeriodEnd(), to.manageUrl());
			case BACK_TO_FREE -> backToFree(sub, to, planName(event.previousPlanCode()));
			case STORE_BILLING_ISSUE -> this.sender.sendStoreBillingIssue(to.email(), to.displayName(), planName, storeName(sub.store()),
					(event.nextChargeAt() != null) ? event.nextChargeAt() : sub.currentPeriodEnd(), to.manageUrl());
			case COMPLIMENTARY_GRANTED -> this.sender.sendComplimentaryGranted(to.email(), to.displayName(), planName,
					complimentaryAccessType(sub), sub.currentPeriodEnd(), limits.maxLinkedAccounts(), limits.maxDevices());
		};
	}

	private static String complimentaryAccessType(Subscription sub) {
		if (sub.lifetime()) {
			return "Lifetime";
		}
		if (!sub.cancelAtPeriodEnd()) {
			return "Recurring (" + ((sub.period() == BillingPeriod.YEARLY) ? "Yearly" : "Monthly") + ")";
		}
		return "Fixed period";
	}

	private Mono<Recipient> recipient(Subscription sub) {
		if (sub.ownerType() == Subscription.OwnerType.USER) {
			return this.users.findById(sub.ownerId())
				.filter(user -> user.status() != User.Status.DELETED && user.email() != null)
				.map(user -> new Recipient(user.email(), user.displayName(),
						(sub.source() == Subscription.Source.REVENUECAT) ? storeManageUrl(sub) : this.mail.pricingUrl()));
		}
		String manageUrl = this.mail.consoleUrl() + "/billing";
		return this.mongo.findById(sub.ownerId(), Business.class)
			.filter(b -> b.status() != Business.Status.DELETED)
			.flatMap(b -> StringUtils.hasText(b.billingEmail()) ? Mono.just(new Recipient(b.billingEmail(), b.name(), manageUrl))
					: this.users.findById(b.ownerUserId())
						.filter(owner -> owner.email() != null)
						.map(owner -> new Recipient(owner.email(), owner.displayName(), manageUrl)));
	}

	/** What one period costs: a Razorpay price, or no amount for the stores (they charge in their own prices). */
	private record Charge(Long amount, String currency, String billedVia) {
	}

	private Mono<Charge> charge(Subscription sub) {
		if (sub.source() == Subscription.Source.REVENUECAT) {
			return Mono.just(new Charge(null, null, storeName(sub.store())));
		}
		return total(sub).map(price -> new Charge(price.getT1(), price.getT2(), "Razorpay"));
	}

	private static String storeName(String store) {
		if (store == null) {
			return "store";
		}
		return switch (store) {
			case "APP_STORE", "MAC_APP_STORE" -> "App Store";
			case "PLAY_STORE" -> "Google Play";
			default -> store;
		};
	}

	/** RevenueCat's management URL, else the store's own subscriptions page. */
	private static String storeManageUrl(Subscription sub) {
		if (StringUtils.hasText(sub.managementUrl())) {
			return sub.managementUrl();
		}
		return "PLAY_STORE".equals(sub.store()) ? "https://play.google.com/store/account/subscriptions"
				: "https://apps.apple.com/account/subscriptions";
	}

	/** The amount charged per period: the price × seats for a Business. */
	private Mono<Tuple2<Long, String>> total(Subscription sub) {
		long quantity = (sub.ownerType() == Subscription.OwnerType.BUSINESS) ? sub.seats() : 1;
		return this.mongo.findOne(Query.query(Criteria.where("razorpayPlanId").is(sub.razorpayPlanId())), PlanPrice.class)
			.map(price -> Tuples.of(price.amount() * quantity, price.currency()));
	}

	/**
	 * Back to the edition's free plan, showing its limits: Personal "free" (accounts in total,
	 * plus the locked count), Business "business-free" (accounts per workspace, no locked line).
	 */
	private Mono<Void> backToFree(Subscription sub, Recipient to, String oldPlanName) {
		if (sub.ownerType() == Subscription.OwnerType.BUSINESS) {
			PlanProperties.Plan free = this.plans.limits(BusinessService.RESTRICTED_PLAN);
			return this.sender.sendBackToFree(to.email(), to.displayName(), oldPlanName, null,
					accounts(free.maxLinkedAccountsPerWorkspace()) + " per workspace", free.maxDevices());
		}
		PlanProperties.Plan free = this.plans.limits("free");
		return lockedCount(sub).flatMap(locked -> this.sender.sendBackToFree(to.email(), to.displayName(), oldPlanName, locked,
				accounts(free.maxLinkedAccounts()), free.maxDevices()));
	}

	private static String accounts(int limit) {
		return (limit < 0) ? "Unlimited accounts" : limit + ((limit == 1) ? " account" : " accounts");
	}

	/** The period of the price the subscription charges (its own period if the price is gone). */
	private Mono<BillingPeriod> pricePeriod(Subscription sub) {
		return this.mongo.findOne(Query.query(Criteria.where("razorpayPlanId").is(sub.razorpayPlanId())), PlanPrice.class)
			.map(PlanPrice::period)
			.defaultIfEmpty(sub.period());
	}

	private static Instant periodStart(Subscription sub) {
		if (sub.currentPeriodEnd() == null) {
			return null;
		}
		ZonedDateTime end = sub.currentPeriodEnd().atZone(UserActivityDay.ACTIVITY_ZONE);
		return ((sub.period() == BillingPeriod.YEARLY) ? end.minusYears(1) : end.minusMonths(1)).toInstant();
	}

	/** Personal linked accounts over the free limit (a Business's email has no such line). */
	private Mono<Long> lockedCount(Subscription sub) {
		int free = this.plans.limits("free").maxLinkedAccounts();
		Query live = Query.query(Criteria.where("userId").is(sub.ownerId()).and("businessId").isNull().and("deletedAt").isNull());
		return this.mongo.count(live, LinkedAccount.class).map(count -> (free < 0) ? 0L : Math.max(0L, count - free));
	}

	private String planName(String planCode) {
		return this.plans.plan(planCode).map(Plan::name).orElse(Plan.displayName(planCode));
	}

	private static void send(String kind, Mono<Void> sending) {
		sending.subscribe(null, error -> log.warn("Could not send {} email: {}", kind, error.toString()));
	}

}
