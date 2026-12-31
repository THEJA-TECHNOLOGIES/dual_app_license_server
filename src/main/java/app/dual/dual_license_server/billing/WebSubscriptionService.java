package app.dual.dual_license_server.billing;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.auth.EmailCodeService;
import app.dual.dual_license_server.auth.SignInBudget;
import app.dual.dual_license_server.billing.dto.response.WebHandoffResponse;
import app.dual.dual_license_server.billing.dto.response.WebSessionResponse;
import app.dual.dual_license_server.billing.dto.response.WebSubscriptionResponse;
import app.dual.dual_license_server.billing.mapper.BillingMapper;
import app.dual.dual_license_server.common.Hashes;
import app.dual.dual_license_server.common.PlanProperties;
import app.dual.dual_license_server.common.exception.ApiException;
import app.dual.dual_license_server.common.exception.ErrorCode;
import app.dual.dual_license_server.common.ratelimit.RateLimiter;
import app.dual.dual_license_server.linkedaccount.LinkedAccountRepository;
import app.dual.dual_license_server.user.User;
import app.dual.dual_license_server.user.UserRepository;

/**
 * The website's Manage subscription page, for active Personal users: a 30-minute session
 * ({@link WebSession}) from an emailed code or from the signed-in app ({@link WebHandoff}), and the
 * plan to show. Read-only: nothing here changes a subscription.
 */
@Service
@RequiredArgsConstructor
public class WebSubscriptionService {

	static final Duration SESSION_TTL = Duration.ofMinutes(30);

	static final Duration HANDOFF_TTL = Duration.ofMinutes(2);

	private static final String BEARER = "Bearer ";

	private final EmailCodeService codes;

	private final SubscriptionService subscriptions;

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
		return sessionId(authorization).flatMap(id -> this.mongo.findOne(live(id), WebSession.class))
			.flatMap(session -> this.users.findById(session.userId()))
			.filter(WebSubscriptionService::allowed)
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.WEB_SESSION_EXPIRED)))
			.flatMap(this::view);
	}

	/** {@code POST /logout}: ends the session; fine when it had ended already. */
	public Mono<Void> logout(String authorization) {
		return sessionId(authorization)
			.flatMap(id -> this.mongo.remove(Query.query(Criteria.where("_id").is(id)), WebSession.class))
			.then();
	}

	private Mono<WebSubscriptionResponse> view(User user) {
		return this.subscriptions.givingPlan(user).map(Optional::of).defaultIfEmpty(Optional.empty()).flatMap(giving -> {
			Subscription sub = giving.orElse(null);
			return Mono.zip(this.linkedAccounts.countByUserIdAndDeletedAtIsNull(user.id()), payments(sub), price(sub)).map(tuple -> {
				List<Payment> payments = tuple.getT2();
				PlanProperties.Plan limits = this.plans.limits(user.planCode());
				return this.mapper.toWebSubscription(user, sub, this.plans.canonicalCode(user.planCode()),
						this.plans.plan(user.planCode()).map(Plan::name).orElse(null), this.plans.isPaid(user.planCode()),
						tuple.getT3().orElse(null), payments.isEmpty() ? null : payments.getFirst(),
						payments.isEmpty() ? null : payments.getLast(), tuple.getT1(), limits);
			});
		});
	}

	/** The subscription's Razorpay charges, oldest first. */
	private Mono<List<Payment>> payments(Subscription sub) {
		return (sub == null) ? Mono.just(List.of())
				: this.mongo.find(Query.query(Criteria.where("subscriptionId").is(sub.id())).with(Sort.by("paidAt")), Payment.class)
					.collectList();
	}

	/** The price the subscription is charged at, which may not be the newest one. */
	private Mono<Optional<PlanPrice>> price(Subscription sub) {
		return (sub == null || sub.razorpayPlanId() == null) ? Mono.just(Optional.empty())
				: this.mongo.findOne(Query.query(Criteria.where("razorpayPlanId").is(sub.razorpayPlanId())), PlanPrice.class)
					.map(Optional::of)
					.defaultIfEmpty(Optional.empty());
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
