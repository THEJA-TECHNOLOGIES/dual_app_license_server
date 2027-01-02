package app.dual.dual_license_server.billing;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.auth.EmailCodeService;
import app.dual.dual_license_server.auth.SignInBudget;
import app.dual.dual_license_server.billing.dto.request.VerifyPaymentRequest;
import app.dual.dual_license_server.billing.dto.response.WebHandoffResponse;
import app.dual.dual_license_server.billing.dto.response.WebPaymentResponse;
import app.dual.dual_license_server.billing.dto.response.WebPlanChangeResponse;
import app.dual.dual_license_server.billing.dto.response.WebPlanQuoteResponse;
import app.dual.dual_license_server.billing.dto.response.WebRefundResponse;
import app.dual.dual_license_server.billing.dto.response.WebSessionResponse;
import app.dual.dual_license_server.billing.dto.response.WebSubscriptionResponse;
import app.dual.dual_license_server.billing.mapper.BillingMapper;
import app.dual.dual_license_server.common.Hashes;
import app.dual.dual_license_server.common.exception.ApiException;
import app.dual.dual_license_server.common.exception.ErrorCode;
import app.dual.dual_license_server.common.ratelimit.RateLimiter;
import app.dual.dual_license_server.linkedaccount.LinkedAccountRepository;
import app.dual.dual_license_server.user.User;
import app.dual.dual_license_server.user.UserRepository;

/**
 * The website's Manage subscription page, for active Personal users: a 30-minute session
 * ({@link WebSession}) from an emailed code or from the signed-in app ({@link WebHandoff}), the plan to
 * show, and buying, changing or cancelling it through Razorpay. Store subscriptions are only shown.
 */
@Service
@RequiredArgsConstructor
public class WebSubscriptionService {

	static final Duration SESSION_TTL = Duration.ofMinutes(30);

	static final Duration HANDOFF_TTL = Duration.ofMinutes(2);

	private static final String BEARER = "Bearer ";

	private final EmailCodeService codes;

	private final SubscriptionService subscriptions;

	private final AutoRefundService autoRefunds;

	private final PlanCatalog plans;

	private final UserRepository users;

	private final LinkedAccountRepository linkedAccounts;

	private final RateLimiter rateLimiter;

	private final BillingMapper mapper;

	private final ReactiveMongoTemplate mongo;

	private final Clock clock;

	/** {@code POST /start}: always completes the same way; only an active Personal account gets a code. */
	public Mono<Void> start(String email, String clientIp) {
		return this.codes.startWebSubscription(email, clientIp, this.users.findByEmail(EmailCodeService.normalize(email))
			.map(WebSubscriptionService::allowed)
			.defaultIfEmpty(false));
	}

	/** {@code POST /verify}: a session for a good code. */
	public Mono<WebSessionResponse> verify(String email, String code, String clientIp) {
		return limit(SignInBudget.CODE_CHECK, clientIp).then(this.codes.verifyWebSubscription(email, code))
			.then(Mono.defer(() -> this.users.findByEmail(EmailCodeService.normalize(email))))
			.filter(WebSubscriptionService::allowed)
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.INVALID_CODE)))
			.flatMap(this::newSession);
	}

	/** {@code POST /handoff}: a code for the signed-in app user to open the page with. */
	public Mono<WebHandoffResponse> handoff(String userId) {
		return this.users.findById(userId)
			.filter(WebSubscriptionService::allowed)
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.PERSONAL_ONLY)))
			.flatMap(user -> limit(SignInBudget.WEB_HANDOFF, user.id()).then(Mono.defer(() -> {
				String code = Hashes.randomToken();
				Instant expiresAt = this.clock.instant().plus(HANDOFF_TTL);
				return this.mongo.insert(new WebHandoff(Hashes.sha256(code), user.id(), expiresAt))
					.thenReturn(new WebHandoffResponse(code, expiresAt));
			})));
	}

	/** {@code POST /handoff/verify}: uses the code up and gives the same session as {@link #verify}. */
	public Mono<WebSessionResponse> verifyHandoff(String code, String clientIp) {
		// Found and removed in one step, so two requests at once can't both pass; the TTL index can run late.
		Query live = live(Hashes.sha256(code));
		return limit(SignInBudget.CODE_CHECK, clientIp).then(this.mongo.findAndRemove(live, WebHandoff.class))
			.flatMap(handoff -> this.users.findById(handoff.userId()))
			.filter(WebSubscriptionService::allowed)
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.INVALID_HANDOFF)))
			.flatMap(this::newSession);
	}

	/** {@code GET /v1/web/subscription}. */
	public Mono<WebSubscriptionResponse> view(String authorization) {
		return signedIn(authorization).flatMap(this::view);
	}

	/** {@code GET /quote}: what the plan costs now; changes nothing. */
	public Mono<WebPlanQuoteResponse> quote(String authorization, String planCode) {
		return signedIn(authorization).flatMap(user -> this.subscriptions.choosePlan(user, planCode))
			.map(choice -> this.mapper.toWebQuote(choice.price(), choice.due(), choice.nextOn()));
	}

	/** {@code POST /change}: what to pay or approve for a first purchase or a change; the plan changes once Razorpay confirms it. */
	public Mono<WebPlanChangeResponse> change(String authorization, String planCode) {
		return signedIn(authorization).flatMap(user -> this.subscriptions.planCheckout(user, planCode))
			.map(started -> new WebPlanChangeResponse(started.checkout(), started.sub().shortUrl()));
	}

	/** {@code POST /payment}: what Razorpay Checkout gave back on the website; gives the plan to show. */
	public Mono<WebSubscriptionResponse> payment(String authorization, VerifyPaymentRequest request) {
		return signedIn(authorization).flatMap(user -> this.subscriptions.confirmPlanCheckout(user.id(), request)
			.then(Mono.defer(() -> this.users.findById(user.id())))
			.flatMap(this::view));
	}

	/**
	 * {@code POST /cancel}: with {@code refund} what was paid for the current plan goes back and that plan
	 * ends at once ({@link AutoRefundService}); without, the plan stays until the paid period ends.
	 */
	public Mono<WebSubscriptionResponse> cancel(String authorization, boolean refund) {
		return signedIn(authorization).flatMap(user -> this.subscriptions.givingPlan(user)
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.NO_SUBSCRIPTION)))
			.flatMap(sub -> {
				if (sub.source() != Subscription.Source.RAZORPAY) {
					return Mono.error(new ApiException((sub.source() == Subscription.Source.REVENUECAT) ? ErrorCode.STORE_SUBSCRIPTION_ACTIVE
							: ErrorCode.NO_SUBSCRIPTION));
				}
				return this.subscriptions.scheduledChange(sub).hasElement().flatMap(scheduled -> {
					if (!scheduled && this.mapper.ends(sub)) {
						return Mono.error(new ApiException(ErrorCode.SUBSCRIPTION_NOT_ACTIVE));
					}
					return refund ? this.subscriptions.dropUnapprovedChanges(user.id()).then(Mono.defer(() -> this.autoRefunds.refund(user, sub)))
							: this.subscriptions.personalCancel(user.id()).then();
				});
			})
			// The plan may have ended.
			.then(Mono.defer(() -> this.users.findById(user.id())))
			.flatMap(this::view));
	}

	/** {@code POST /logout}: ends the session; fine when it had ended already. */
	public Mono<Void> logout(String authorization) {
		return sessionId(authorization)
			.flatMap(id -> this.mongo.remove(Query.query(Criteria.where("_id").is(id)), WebSession.class))
			.then();
	}

	private Mono<WebSubscriptionResponse> view(User user) {
		return this.subscriptions.givingPlan(user).map(Optional::of).defaultIfEmpty(Optional.empty()).flatMap(giving -> {
			Subscription held = giving.orElse(null);
			Mono<Optional<Subscription>> change = (held == null) ? Mono.just(Optional.empty())
					: this.subscriptions.scheduledChange(held).map(Optional::of).defaultIfEmpty(Optional.empty());
			return Mono.zip(this.linkedAccounts.countByUserIdAndDeletedAtIsNull(user.id()), this.autoRefunds.standing(user.id(), held), price(held), change)
				.flatMap(found -> {
					Subscription scheduled = found.getT4().orElse(null);
					// Its replacement renews instead, so the plan isn't ending.
					Subscription sub = (scheduled != null) ? held.withCancelAtPeriodEnd(false) : held;
					AutoRefundService.Standing standing = found.getT2();
					return this.autoRefunds.made(standing.used())
						.map(refunds -> toView(user, sub, scheduled, found.getT3().orElse(null), standing, refunds, found.getT1()));
				});
		});
	}

	private WebSubscriptionResponse toView(User user, Subscription sub, Subscription scheduled, PlanPrice price,
			AutoRefundService.Standing standing, List<Refund> refunds, long accountsUsed) {
		List<Payment> payments = standing.payments();
		boolean razorpay = sub != null && sub.source() == Subscription.Source.RAZORPAY;
		Payment first = (!razorpay || payments.isEmpty()) ? null : payments.getFirst();
		Payment last = (!razorpay || payments.isEmpty()) ? null : payments.getLast();
		boolean ends = sub != null && this.mapper.ends(sub);
		boolean paid = this.plans.isPaid(user.planCode());
		// Unknown (null) while a just-made payment hasn't arrived, so the page promises nothing.
		Boolean withRefund = (!paid || ends) ? Boolean.FALSE
				: (first == null) ? null : Boolean.valueOf(standing.available(this.clock.instant()));
		WebRefundResponse refund = refunds.isEmpty() ? null : this.mapper.toWebRefund(standing.used(), refunds,
				planName(standing.used().planCode()), payments.stream().filter(payment -> payment.id().equals(refunds.getFirst().paymentId()))
					.map(Payment::method).filter(Objects::nonNull).findFirst().orElse(null));
		PlanPrice next = (scheduled == null) ? price : null;
		WebPaymentResponse latest = (last == null || !last.subscriptionId().equals(sub.id())) ? null
				: this.mapper.toWebPayment(last, this.plans.canonicalCode(sub.planCode()), planName(sub.planCode()), next,
						(ends || next == null) ? null : sub.currentPeriodEnd());
		return this.mapper.toWebSubscription(user, sub, this.plans.canonicalCode(user.planCode()), planName(user.planCode()), paid, price,
				first, last, accountsUsed, this.plans.limits(user.planCode()), withRefund,
				Boolean.TRUE.equals(withRefund) ? standing.total() : null, refund, latest,
				(scheduled == null) ? null : planName(scheduled.planCode()), scheduled);
	}

	private String planName(String planCode) {
		return this.plans.plan(planCode).map(Plan::name).orElse(null);
	}

	/** The price the subscription is charged at, which may not be the newest one. */
	private Mono<Optional<PlanPrice>> price(Subscription sub) {
		return (sub == null || sub.razorpayPlanId() == null) ? Mono.just(Optional.empty())
				: this.mongo.findOne(Query.query(Criteria.where("razorpayPlanId").is(sub.razorpayPlanId())), PlanPrice.class)
					.map(Optional::of)
					.defaultIfEmpty(Optional.empty());
	}

	/** The user of a live session; 401 without one. */
	private Mono<User> signedIn(String authorization) {
		return sessionId(authorization).flatMap(id -> this.mongo.findOne(live(id), WebSession.class))
			.flatMap(session -> this.users.findById(session.userId()))
			.filter(WebSubscriptionService::allowed)
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.WEB_SESSION_EXPIRED)));
	}

	private Mono<WebSessionResponse> newSession(User user) {
		String token = Hashes.randomToken();
		Instant expiresAt = this.clock.instant().plus(SESSION_TTL);
		return this.mongo.insert(new WebSession(Hashes.sha256(token), user.id(), expiresAt))
			.thenReturn(new WebSessionResponse(token, expiresAt));
	}

	private Query live(String id) {
		return Query.query(Criteria.where("_id").is(id).and("expiresAt").gt(this.clock.instant()));
	}

	/** The stored id of the session in an {@code Authorization} header; empty without one. */
	private static Mono<String> sessionId(String authorization) {
		return (authorization == null || !authorization.regionMatches(true, 0, BEARER, 0, BEARER.length())) ? Mono.empty()
				: Mono.just(Hashes.sha256(authorization.substring(BEARER.length()).trim()));
	}

	private Mono<Void> limit(SignInBudget budget, String key) {
		return this.rateLimiter.check(budget.keyPrefix + key, budget.perHour, SignInBudget.WINDOW);
	}

	private static boolean allowed(User user) {
		return user.isActive() && user.edition() != User.Edition.BUSINESS;
	}

}
