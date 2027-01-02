package app.dual.dual_license_server.billing;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.MissingNode;

import app.dual.dual_license_server.billing.Subscription.OwnerType;
import app.dual.dual_license_server.billing.Subscription.Status;
import app.dual.dual_license_server.billing.dto.request.BusinessCheckoutRequest;
import app.dual.dual_license_server.billing.dto.request.ChangePlanRequest;
import app.dual.dual_license_server.billing.dto.request.CheckoutRequest;
import app.dual.dual_license_server.billing.dto.request.VerifyPaymentRequest;
import app.dual.dual_license_server.billing.dto.response.BusinessBillingResponse;
import app.dual.dual_license_server.billing.dto.response.CheckoutResponse;
import app.dual.dual_license_server.billing.dto.response.SeatChangeResponse;
import app.dual.dual_license_server.billing.dto.response.SeatChangeResponse.Result;
import app.dual.dual_license_server.billing.dto.response.SubscriptionResponse;
import app.dual.dual_license_server.billing.event.BillingEmailEvent;
import app.dual.dual_license_server.billing.mapper.BillingMapper;
import app.dual.dual_license_server.business.AuditService;
import app.dual.dual_license_server.business.Business;
import app.dual.dual_license_server.business.BusinessRole;
import app.dual.dual_license_server.business.BusinessService;
import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.common.exception.ApiException;
import app.dual.dual_license_server.common.exception.ErrorCode;
import app.dual.dual_license_server.common.ratelimit.RateLimiter;
import app.dual.dual_license_server.user.User;

/**
 * Razorpay subscriptions of Personal users (desktop and web) and Businesses (quantity = seats):
 * checkout, verify, change, cancel and seats, the effects of webhook events, the immediate cancel
 * when an owner is deleted, and the hourly clean-up. Every state change is a conditional update,
 * so verify and webhooks in either order, repeated events and repeated job runs act once.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SubscriptionService {

	/** Statuses that count as "already subscribed". */
	static final Set<Status> SUBSCRIBED = EnumSet.of(Status.AUTHENTICATED, Status.ACTIVE, Status.PENDING);

	/** Statuses Razorpay may still charge. */
	static final Set<Status> LIVE = EnumSet.of(Status.CREATED, Status.AUTHENTICATED, Status.ACTIVE, Status.PENDING,
			Status.HALTED);

	/** How long a replacement subscription waits for the payer's approval. */
	private static final Duration APPROVAL_TIME = Duration.ofHours(24);

	private static final ZoneId BILLING_ZONE = ZoneId.of("Asia/Kolkata");

	private static final DateTimeFormatter ADDON_DATE = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);

	/** RevenueCat statuses that give the plan. */
	static final Set<Status> STORE_PAYING = EnumSet.of(Status.ACTIVE, Status.BILLING_ISSUE);

	/** RevenueCat renewal states in which the subscription renews. */
	private static final Set<String> RENEWS = Set.of("will_renew", "will_change_product", "requires_price_increase_consent",
			"has_already_renewed");

	private final ReactiveMongoTemplate mongo;

	private final RazorpayClient razorpay;

	private final RazorpayProperties properties;

	private final RevenueCatClient revenueCat;

	private final RevenueCatProperties revenueCatProperties;

	private final PriceService prices;

	private final PlanCatalog catalog;

	private final BusinessService business;

	private final AuditService audit;

	private final RateLimiter rateLimiter;

	private final ApplicationEventPublisher events;

	private final BillingMapper mapper;

	private final Clock clock;

	/** Who pays: a user or a Business. */
	record Owner(OwnerType type, String id) {
	}

	// Personal

	/** {@code POST /v1/billing/razorpay/subscriptions}. */
	public Mono<CheckoutResponse> personalCheckout(String userId, CheckoutRequest request) {
		String region = PriceService.region(request.region());
		if (!paidPlanOf(request.planCode(), User.Edition.PERSONAL)) {
			return Mono.error(badField("planCode", "must be a paid Personal plan"));
		}
		Owner owner = new Owner(OwnerType.USER, userId);
		return personalUser(userId).then(settleReplacements(owner)).then(Mono.defer(() -> checkout(owner, request.planCode(), request.period(), region, 1,
				Map.of("userId", userId, "planCode", request.planCode(), "period", request.period().name(), "region", region))));
	}

	/** {@code POST /v1/billing/razorpay/verify}. */
	public Mono<SubscriptionResponse> personalVerify(String userId, VerifyPaymentRequest request) {
		return personalUser(userId).then(verify(new Owner(OwnerType.USER, userId), request));
	}

	/** {@code POST /v1/billing/razorpay/cancel}. */
	public Mono<SubscriptionResponse> personalCancel(String userId) {
		Owner owner = new Owner(OwnerType.USER, userId);
		return personalUser(userId).then(settleReplacements(owner)).then(Mono.defer(() -> cancel(owner)));
	}

	/** {@code POST /v1/billing/razorpay/change}. */
	public Mono<SubscriptionResponse> personalChange(String userId, ChangePlanRequest request) {
		Owner owner = new Owner(OwnerType.USER, userId);
		return personalUser(userId).then(settleReplacements(owner)).then(Mono.defer(() -> change(owner, request)));
	}

	/** {@code GET /v1/billing/subscription}: empty when there is none. */
	public Mono<SubscriptionResponse> personalSubscription(String userId) {
		return current(new Owner(OwnerType.USER, userId)).map(this.mapper::toSubscription);
	}

	// Personal, on the website's Manage subscription page

	/** What choosing a plan costs: {@code sub} is the subscription it changes (null for a first purchase), {@code due} is in minor units. */
	record PlanChoice(Subscription sub, PlanPrice price, long due, Instant nextOn) {
	}

	/**
	 * The price of {@code planCode} for the user now. A first purchase is monthly at the Indian price. A
	 * change keeps the subscription's period and region: a higher plan costs the difference for the days
	 * left, a lower one nothing until the next renewal. Only an ACTIVE Razorpay subscription that renews
	 * and has no change under way can change.
	 */
	Mono<PlanChoice> choosePlan(User user, String planCode) {
		if (!paidPlanOf(planCode, User.Edition.PERSONAL)) {
			return Mono.error(badField("planCode", "must be a paid Personal plan"));
		}
		Instant now = this.clock.instant();
		Mono<PlanChoice> first = Mono.defer(() -> price(planCode, "IN", BillingPeriod.MONTHLY)
			.map(price -> new PlanChoice(null, price, price.amount(), now.atZone(BILLING_ZONE).plusMonths(1).toInstant())));
		return givingPlan(user).flatMap(sub -> {
			if (sub.source() != Subscription.Source.RAZORPAY) {
				return Mono.error(new ApiException((sub.source() == Subscription.Source.REVENUECAT) ? ErrorCode.STORE_SUBSCRIPTION_ACTIVE
						: ErrorCode.NO_SUBSCRIPTION));
			}
			if (this.catalog.canonicalCode(planCode).equals(this.catalog.canonicalCode(sub.planCode()))) {
				return Mono.error(new ApiException(ErrorCode.ALREADY_SUBSCRIBED));
			}
			if (sub.status() == Status.AUTHENTICATED) {
				return Mono.error(new ApiException(ErrorCode.CHANGE_PENDING));
			}
			if (sub.replacedBySubscriptionId() != null) {
				return scheduledChange(sub).hasElement().flatMap(scheduled -> Mono.error(new ApiException(scheduled ? ErrorCode.CHANGE_PENDING
						: ErrorCode.SUBSCRIPTION_NOT_ACTIVE)));
			}
			if (sub.status() != Status.ACTIVE || sub.cancelAtPeriodEnd() || sub.currentPeriodEnd() == null
					|| !sub.currentPeriodEnd().isAfter(now)) {
				return Mono.error(new ApiException(ErrorCode.SUBSCRIPTION_NOT_ACTIVE));
			}
			return Mono.zip(price(planCode, sub.region(), sub.period()), priceOf(sub)).map(prices -> {
				long more = prices.getT1().amount() - prices.getT2().amount();
				int tiers = Integer.compare(this.catalog.tier(planCode), this.catalog.tier(sub.planCode()));
				boolean upgrade = tiers > 0 || (tiers == 0 && more > 0);
				long due = (upgrade && more > 0) ? upfrontAmount(more, 1, sub.period(), sub.currentPeriodEnd(), now) : 0;
				return new PlanChoice(sub, prices.getT1(), due, sub.currentPeriodEnd());
			});
		}).switchIfEmpty(first);
	}

	/** The subscription to pay for or approve, with what Razorpay Checkout needs to open it on the website. */
	record PlanCheckout(Subscription sub, CheckoutResponse checkout) {
	}

	/**
	 * What the user pays for, or approves, to get {@code planCode}; nothing changes before
	 * that. Razorpay can't update a UPI or bank mandate, so a change is a replacement subscription
	 * from the next renewal, with the price of {@link #choosePlan} charged on approval.
	 */
	Mono<PlanCheckout> planCheckout(User user, String planCode) {
		Owner owner = new Owner(OwnerType.USER, user.id());
		return settleReplacements(owner).then(Mono.defer(() -> choosePlan(user, planCode)))
			.flatMap(choice -> ((choice.sub() == null) ? buy(owner, choice.price())
					: this.rateLimiter.check("checkout:" + owner.id(), 10, Duration.ofHours(1))
						.then(Mono.defer(() -> createReplacement(choice.sub(), choice.price(), 1, choice.due(), "Upgrade", user.id()))))
				.map(sub -> new PlanCheckout(sub, new CheckoutResponse(sub.externalId(), this.properties.keyId(), choice.due(),
						choice.price().currency(), planName(planCode), 1))));
	}

	/**
	 * Razorpay Checkout finished on the website: applies it like {@link #personalVerify} and stores a first
	 * purchase's payment at once, so the page can show it before the webhook arrives (which then changes nothing).
	 */
	Mono<Void> confirmPlanCheckout(String userId, VerifyPaymentRequest request) {
		return personalVerify(userId, request)
			.then(this.mongo.findOne(Query.query(Criteria.where("externalId").is(request.razorpaySubscriptionId())), Subscription.class))
			// Approving a change may charge a small amount Razorpay gives back; an upgrade's price is stored by the approval.
			.filter(sub -> sub.replacesSubscriptionId() == null)
			.flatMap(sub -> this.razorpay.fetchPayment(request.razorpayPaymentId())
				.filter(payment -> "captured".equals(payment.path("status").asString("")))
				.flatMap(payment -> storePayment(sub, payment, Payment.Kind.SUBSCRIPTION))
				.onErrorResume(error -> {
					log.warn("Could not store the first payment of subscription {} yet; the webhook does: {}", sub.externalId(),
							error.getClass().getSimpleName());
					return Mono.empty();
				}));
	}

	/** A checkout of the last hour that is still unpaid is opened again, so going back never leaves two to pay. */
	private Mono<Subscription> buy(Owner owner, PlanPrice price) {
		Query unpaid = razorpayOf(owner).addCriteria(Criteria.where("status").is(Status.CREATED).and("razorpayPlanId").is(price.razorpayPlanId())
			.and("replacesSubscriptionId").isNull().and("createdAt").gt(this.clock.instant().minus(Duration.ofHours(1))))
			.with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(1);
		return this.mongo.findOne(unpaid, Subscription.class)
			.switchIfEmpty(Mono.defer(() -> personalCheckout(owner.id(), new CheckoutRequest(price.planCode(), price.period(), "IN"))
				.flatMap(created -> this.mongo.findOne(Query.query(Criteria.where("externalId").is(created.subscriptionId())), Subscription.class))));
	}

	/** Drops plan changes the user never approved, before a refund, so their page can't be paid afterwards. */
	Mono<Void> dropUnapprovedChanges(String userId) {
		return settleReplacements(new Owner(OwnerType.USER, userId));
	}

	/** The approved replacement that takes over from {@code sub} at its next renewal; empty without one. */
	Mono<Subscription> scheduledChange(Subscription sub) {
		return (sub.replacedBySubscriptionId() == null) ? Mono.empty()
				: this.mongo.findById(sub.replacedBySubscriptionId(), Subscription.class).filter(next -> next.status() == Status.AUTHENTICATED);
	}

	private Mono<PlanPrice> price(String planCode, String region, BillingPeriod period) {
		return this.prices.current(planCode, region, period).switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.NO_PRICE)));
	}

	/** The price {@code sub} is charged at, which may not be the newest one. */
	private Mono<PlanPrice> priceOf(Subscription sub) {
		return this.mongo.findOne(Query.query(Criteria.where("razorpayPlanId").is(sub.razorpayPlanId())), PlanPrice.class)
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.NO_PRICE)));
	}

	private Mono<User> personalUser(String userId) {
		return this.mongo.findById(userId, User.class)
			.filter(user -> user.edition() != User.Edition.BUSINESS)
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.PERSONAL_ONLY)));
	}

	// Business

	/** {@code POST /v1/business/billing/subscription}: OWNER or BILLING; seats at least the plan's minimum and those in use. */
	public Mono<CheckoutResponse> businessCheckout(String userId, BusinessCheckoutRequest request) {
		if (!paidPlanOf(request.planCode(), User.Edition.BUSINESS)) {
			return Mono.error(badField("planCode", "must be a paid Business plan"));
		}
		return billingBusiness(userId).flatMap(b -> this.business.requireMinimumSeats(b, request.planCode(), request.seats())
			.then(settleReplacements(owner(b))).then(Mono.defer(() -> {
			String region = PriceService.region(BusinessService.countryCode(b));
			return checkout(owner(b), request.planCode(), request.period(), region, request.seats(), Map.of("businessId", b.id(),
					"planCode", request.planCode(), "period", request.period().name(), "region", region));
		})));
	}

	/** {@code POST /v1/business/billing/verify}. */
	public Mono<BusinessBillingResponse> businessVerify(String userId, VerifyPaymentRequest request) {
		return billingBusiness(userId).flatMap(b -> verify(owner(b), request).then(businessBilling(b.id())));
	}

	/** {@code POST /v1/business/billing/cancel}. */
	public Mono<BusinessBillingResponse> businessCancel(String userId) {
		return billingBusiness(userId).flatMap(b -> settleReplacements(owner(b)).then(Mono.defer(() -> cancel(owner(b))))
			.then(businessBilling(b.id())));
	}

	/** {@code POST /v1/business/billing/change}. */
	public Mono<BusinessBillingResponse> businessChange(String userId, ChangePlanRequest request) {
		return billingBusiness(userId).flatMap(b -> {
			// change() refuses a wrong plan code or a missing subscription; this only adds the new plan's minimum seats.
			Mono<Void> enoughSeats = !paidPlanOf(request.planCode(), User.Edition.BUSINESS) ? Mono.empty()
					: subscribed(owner(b)).flatMap(sub -> this.business.requireMinimumSeats(b, request.planCode(), sub.seats()));
			return enoughSeats.then(settleReplacements(owner(b))).then(Mono.defer(() -> change(owner(b), request))).then(businessBilling(b.id()));
		});
	}

	/**
	 * {@code POST /v1/business/billing/seats}: never below the plan's minimum or the seats in use.
	 * Razorpay can update a card subscription: more seats apply now, fewer at cycle end. A UPI or
	 * bank mandate needs a new approval, see {@link #replaceForSeats}. A change still waiting for
	 * approval is dropped first. Audited {@code seats.add} or {@code seats.remove} once it is made.
	 */
	public Mono<SeatChangeResponse> businessSeats(String userId, int seats) {
		return billingBusiness(userId).flatMap(b -> {
			Mono<Subscription> paid = subscribed(owner(b)).switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.NO_SUBSCRIPTION)));
			return paid.flatMap(sub -> this.business.requireMinimumSeats(b, sub.planCode(), seats))
				.then(settleReplacements(owner(b)))
				.then(paid)
				.flatMap(sub -> {
					if (seats == sub.seats() && sub.scheduledSeats() == null) {
						return Mono.just(new SeatChangeResponse(Result.APPLIED, seats, null, null, null));
					}
					if (sub.scheduledSeats() != null && seats == sub.scheduledSeats()) {
						return Mono.just(new SeatChangeResponse(Result.SCHEDULED, sub.seats(), seats, sub.scheduledAt(), null));
					}
					return updatable(sub).flatMap(update -> update ? updateSeats(b, sub, userId, seats) : replaceForSeats(b, sub, userId, seats));
				});
		});
	}

	/** Whether Razorpay can update the subscription: only one that is paid by card and has started. */
	private Mono<Boolean> updatable(Subscription sub) {
		if (sub.status() == Status.AUTHENTICATED) {
			return Mono.just(false);
		}
		Query latest = Query.query(Criteria.where("subscriptionId").is(sub.id()).and("status").is("captured"))
			.with(Sort.by(Sort.Direction.DESC, "paidAt", "_id")).limit(1);
		return this.mongo.findOne(latest, Payment.class)
			.flatMap(payment -> (payment.method() != null) ? Mono.just(payment.method())
					: this.razorpay.fetchPayment(payment.razorpayPaymentId()).map(found -> found.path("method").asString("")))
			.switchIfEmpty(Mono.defer(() -> this.razorpay.fetchSubscription(sub.externalId())
				.map(found -> found.path("payment_method").asString(""))))
			.onErrorResume(ApiException.class, error -> {
				log.warn("Could not read how subscription {} is paid: {}", sub.externalId(), error.getMessage());
				return Mono.just("");
			})
			.map("card"::equals);
	}

	private Mono<SeatChangeResponse> updateSeats(Business b, Subscription sub, String userId, int seats) {
		Instant now = this.clock.instant();
		boolean fewer = seats < sub.seats();
		boolean pending = sub.scheduledSeats() != null && (sub.scheduledAt() == null || sub.scheduledAt().isAfter(now));
		Mono<Void> dropScheduled = pending ? this.razorpay.cancelScheduledChanges(sub.externalId()).then() : Mono.empty();
		Mono<Void> change = (seats == sub.seats()) ? Mono.empty() : Mono.defer(() -> this.razorpay.updateSubscription(sub.externalId(),
				Map.of("quantity", seats, "schedule_change_at", fewer ? "cycle_end" : "now")).then());
		Update update = new Update().set("updatedAt", now);
		if (fewer) {
			update.set("scheduledSeats", seats).set("scheduledAt", sub.currentPeriodEnd());
		}
		else {
			update.set("seats", seats).unset("scheduledSeats").unset("scheduledAt");
		}
		Mono<Void> applied = fewer ? Mono.empty() : this.mongo.updateFirst(byId(b.id()),
				new Update().set("seats", seats).set("updatedAt", now), Business.class).then();
		return dropScheduled.then(change)
			.then(this.mongo.updateFirst(byId(sub.id()), update, Subscription.class))
			.then(applied)
			.then(auditSeats(b, userId, sub, seats))
			.thenReturn(fewer ? new SeatChangeResponse(Result.SCHEDULED, sub.seats(), seats, sub.currentPeriodEnd(), null)
					: new SeatChangeResponse(Result.APPLIED, seats, null, null, null));
	}

	private Mono<Void> auditSeats(Business b, String userId, Subscription sub, int seats) {
		boolean fewer = seats < sub.seats();
		return this.audit.record(AuditService.Entry.builder()
			.businessId(b.id())
			.actorUserId(userId)
			.action(fewer ? "seats.remove" : "seats.add")
			.targetType("BUSINESS")
			.targetId(b.id())
			.targetLabel(b.name())
			.details(Map.of("before", sub.seats(), "after", seats, "applies", fewer ? "cycle_end" : "now"))
			.build());
	}

	/**
	 * A new Razorpay subscription with the new quantity that starts when the paid period of
	 * {@code sub} ends; approving it charges extra seats for the rest of that period. Nothing
	 * changes until {@link #approve}.
	 */
	private Mono<SeatChangeResponse> replaceForSeats(Business b, Subscription sub, String userId, int seats) {
		Instant now = this.clock.instant();
		Instant start = sub.currentPeriodEnd();
		if (!EnumSet.of(Status.ACTIVE, Status.AUTHENTICATED).contains(sub.status()) || sub.cancelAtPeriodEnd() || start == null
				|| !start.isAfter(now)) {
			return Mono.error(new ApiException(ErrorCode.SUBSCRIPTION_NOT_ACTIVE,
					"Seats can't change now: the last payment failed or the subscription was cancelled."));
		}
		return this.rateLimiter.check("checkout:" + b.id(), 10, Duration.ofHours(1))
			.then(priceOf(sub))
			.flatMap(price -> {
				long upfront = upfrontAmount(price.amount(), seats - sub.seats(), sub.period(), start, now);
				return createReplacement(sub, price, seats, upfront, "Extra seats", userId)
					.map(replacement -> new SeatChangeResponse(Result.APPROVAL_NEEDED, sub.seats(), null, null,
							new CheckoutResponse(replacement.externalId(), this.properties.keyId(), upfront, price.currency(),
									planName(sub.planCode()), seats)));
			});
	}

	/**
	 * Creates and stores the subscription that replaces {@code sub} when its paid period ends, at
	 * {@code price}; approving it charges {@code upfront} (named {@code upfrontFor}) when above 0.
	 */
	private Mono<Subscription> createReplacement(Subscription sub, PlanPrice price, int seats, long upfront, String upfrontFor, String userId) {
		Instant now = this.clock.instant();
		Instant start = sub.currentPeriodEnd();
		Map<String, Object> body = new HashMap<>();
		body.put("plan_id", price.razorpayPlanId());
		body.put("total_count", totalCount(sub.period()));
		body.put("quantity", seats);
		body.put("start_at", start.getEpochSecond());
		body.put("customer_notify", 1);
		body.put("notes", Map.of("planCode", price.planCode(), "region", sub.region(), "replaces", sub.externalId(),
				(sub.ownerType() == OwnerType.BUSINESS) ? "businessId" : "userId", sub.ownerId()));
		if (upfront > 0) {
			body.put("addons", List.of(Map.of("item", Map.of("name", upfrontFor + " until " + ADDON_DATE.format(start.atZone(BILLING_ZONE)),
					"amount", upfront, "currency", price.currency()))));
		}
		return this.razorpay.createSubscription(body).flatMap(created -> this.mongo.insert(Subscription.builder()
			.id(Ids.newId())
			.ownerType(sub.ownerType())
			.ownerId(sub.ownerId())
			.source(Subscription.Source.RAZORPAY)
			.externalId(created.path("id").asString())
			.planCode(price.planCode())
			.razorpayPlanId(price.razorpayPlanId())
			.period(sub.period())
			.region(sub.region())
			.seats(seats)
			.status(Status.CREATED)
			.currentPeriodEnd(start)
			.createdAt(now)
			.updatedAt(now)
			.shortUrl(nullIfBlank(created.path("short_url").asString("")))
			.replacesSubscriptionId(sub.id())
			.pendingSeats(seats)
			.upfrontAmount((upfront > 0) ? upfront : null)
			.requestedByUserId(userId)
			.build()));
	}

	/**
	 * What {@code added} seats (or, with 1, a dearer plan's {@code unitAmount} more) cost for the rest of the
	 * paid period, in minor units rounded half up to whole rupees; 0 for fewer seats or under one rupee.
	 */
	static long upfrontAmount(long unitAmount, int added, BillingPeriod period, Instant periodEnd, Instant now) {
		if (added <= 0) {
			return 0;
		}
		ZonedDateTime end = periodEnd.atZone(BILLING_ZONE);
		Instant start = ((period == BillingPeriod.YEARLY) ? end.minusYears(1) : end.minusMonths(1)).toInstant();
		long whole = Duration.between(start, periodEnd).toSeconds();
		long left = Math.min(whole, Duration.between(now, periodEnd).toSeconds());
		return BigDecimal.valueOf(unitAmount)
			.multiply(BigDecimal.valueOf(added))
			.multiply(BigDecimal.valueOf(left))
			.divide(BigDecimal.valueOf(whole).multiply(BigDecimal.valueOf(100)), 0, RoundingMode.HALF_UP)
			.longValueExact() * 100;
	}

	/** Charges until a Razorpay subscription completes: 10 years. */
	private static int totalCount(BillingPeriod period) {
		return (period == BillingPeriod.MONTHLY) ? 120 : 10;
	}

	/** {@code GET /v1/business/billing}: OWNER or BILLING. */
	public Mono<BusinessBillingResponse> businessBillingView(String userId) {
		return billingBusiness(userId).flatMap(b -> businessBilling(b.id()));
	}

	private Mono<BusinessBillingResponse> businessBilling(String businessId) {
		Owner owner = new Owner(OwnerType.BUSINESS, businessId);
		Query payments = Query.query(Criteria.where("ownerType").is(OwnerType.BUSINESS).and("ownerId").is(businessId))
			.with(Sort.by(Sort.Direction.DESC, "paidAt")).limit(24);
		return Mono.zip(this.mongo.findById(businessId, Business.class),
				current(owner).map(Optional::of).defaultIfEmpty(Optional.empty()),
				this.mongo.find(payments, Payment.class).map(this.mapper::toPayment).collectList(),
				subscribed(owner).mapNotNull(Subscription::shortUrl).defaultIfEmpty(""),
				this.mongo.findOne(waitingReplacements(owner), Subscription.class).map(waiting -> Optional.of(waiting.pendingSeats()))
					.defaultIfEmpty(Optional.empty()))
			.map(found -> this.mapper.toBusinessBilling(found.getT1(), found.getT2().orElse(null), found.getT3(),
					nullIfBlank(found.getT4()), found.getT5().orElse(null)));
	}

	private Mono<Business> billingBusiness(String userId) {
		return this.business.businessFor(userId, BusinessRole.OWNER, BusinessRole.BILLING);
	}

	private static Owner owner(Business b) {
		return new Owner(OwnerType.BUSINESS, b.id());
	}

	// Shared flows

	/**
	 * Picks the price (region, else US), refuses when already subscribed, cancels a HALTED one
	 * first, creates the Razorpay subscription and stores it as CREATED.
	 */
	private Mono<CheckoutResponse> checkout(Owner owner, String planCode, BillingPeriod period, String region, int quantity,
			Map<String, String> notes) {
		Query storeActive = ofOwner(owner).addCriteria(Criteria.where("source").is(Subscription.Source.REVENUECAT)
			.and("status").is(Status.ACTIVE));
		return this.rateLimiter.check("checkout:" + owner.id(), 10, Duration.ofHours(1))
			.then(this.mongo.exists(storeActive, Subscription.class))
			.flatMap(store -> store ? Mono.<Void>error(new ApiException(ErrorCode.STORE_SUBSCRIPTION_ACTIVE)) : Mono.<Void>empty())
			.then(subscriptions(owner, SUBSCRIBED).next()
				.flatMap(existing -> Mono.error(new ApiException(ErrorCode.ALREADY_SUBSCRIBED).with("source", existing.source().name()))))
			.then(subscriptions(owner, EnumSet.of(Status.HALTED)).concatMap(this::cancelNow).then())
			.then(this.prices.current(planCode, region, period).switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.NO_PRICE))))
			.flatMap(price -> {
				Map<String, Object> body = new HashMap<>();
				body.put("plan_id", price.razorpayPlanId());
				body.put("total_count", totalCount(period));
				body.put("customer_notify", 1);
				body.put("notes", notes);
				if (owner.type() == OwnerType.BUSINESS) {
					body.put("quantity", quantity);
				}
				return this.razorpay.createSubscription(body).flatMap(created -> {
					Instant now = this.clock.instant();
					Subscription sub = new Subscription(Ids.newId(), owner.type(), owner.id(), Subscription.Source.RAZORPAY,
							created.path("id").asString(), planCode, price.razorpayPlanId(), period, price.region(), quantity,
							Status.CREATED, null, false, null, null, now, now, null, null, null, false,
							nullIfBlank(created.path("short_url").asString("")), null, null, null, null, null, null, null);
					return this.mongo.insert(sub).thenReturn(new CheckoutResponse(sub.externalId(), this.properties.keyId(),
							price.amount() * quantity, price.currency(), planName(planCode), quantity));
				});
			});
	}

	/**
	 * Checks the Checkout signature, then activates a CREATED subscription with the period end
	 * Razorpay reports. One that is already paying is returned as it is; any other is refused, so
	 * an old signature never brings an ended plan back. A replacement is approved instead ({@link #approve}).
	 */
	private Mono<SubscriptionResponse> verify(Owner owner, VerifyPaymentRequest request) {
		byte[] signed = (request.razorpayPaymentId() + "|" + request.razorpaySubscriptionId()).getBytes(StandardCharsets.UTF_8);
		if (!Signatures.valid(this.properties.keySecret(), signed, request.razorpaySignature())) {
			return Mono.error(new ApiException(ErrorCode.INVALID_PAYMENT_SIGNATURE));
		}
		Query mine = Query.query(Criteria.where("externalId").is(request.razorpaySubscriptionId()).and("ownerType").is(owner.type())
			.and("ownerId").is(owner.id()));
		return this.mongo.findOne(mine, Subscription.class)
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.NO_SUBSCRIPTION)))
			.flatMap(sub -> {
				if (unstartedReplacement(sub)) {
					return approve(sub).then(storeTopUp(sub, request.razorpayPaymentId()));
				}
				if (SUBSCRIBED.contains(sub.status())) {
					return Mono.empty();
				}
				if (sub.status() != Status.CREATED) {
					return Mono.error(new ApiException(ErrorCode.SUBSCRIPTION_NOT_ACTIVE));
				}
				return this.razorpay.fetchSubscription(sub.externalId())
					.flatMap(found -> activate(sub, epoch(found.path("current_end")), Criteria.where("status").is(Status.CREATED)));
			})
			.then(current(owner).map(this.mapper::toSubscription));
	}

	/**
	 * {@code cancel}: at cycle end (the plan stays until {@code currentPeriodEnd}); a HALTED one
	 * is cancelled at once and its plan ended without another email. A replacement that hasn't
	 * started has no cycle yet, so Razorpay cancels it at once; its plan stays until then too.
	 */
	private Mono<SubscriptionResponse> cancel(Owner owner) {
		return latest(owner, EnumSet.of(Status.AUTHENTICATED, Status.ACTIVE, Status.PENDING, Status.HALTED))
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.NO_SUBSCRIPTION)))
			.flatMap(sub -> (sub.status() == Status.HALTED) ? cancelNow(sub).then(endPlan(sub, false))
					: this.razorpay.cancelSubscription(sub.externalId(), sub.status() != Status.AUTHENTICATED)
						.then(this.mongo.updateFirst(byId(sub.id()), new Update().set("cancelAtPeriodEnd", true)
							.set("status", (sub.status() == Status.AUTHENTICATED) ? Status.CANCELLED : sub.status())
							.set("updatedAt", this.clock.instant()), Subscription.class))
						.doOnSuccess(_ -> email(BillingEmailEvent.Kind.SUBSCRIPTION_CANCELLED, sub.id(), null, null))
						.then())
			.then(current(owner).map(this.mapper::toSubscription));
	}

	/** {@code change}: an upgrade (higher plan, or monthly to yearly) now, a downgrade at cycle end. */
	private Mono<SubscriptionResponse> change(Owner owner, ChangePlanRequest request) {
		User.Edition edition = (owner.type() == OwnerType.BUSINESS) ? User.Edition.BUSINESS : User.Edition.PERSONAL;
		if (!paidPlanOf(request.planCode(), edition)) {
			return Mono.error(badField("planCode", (edition == User.Edition.BUSINESS) ? "must be a paid Business plan" : "must be a paid Personal plan"));
		}
		return subscribed(owner).switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.NO_SUBSCRIPTION)))
			.flatMap(sub -> this.prices.current(request.planCode(), sub.region(), request.period())
				.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.NO_PRICE)))
				.flatMap(price -> {
					int from = this.catalog.tier(sub.planCode());
					int to = this.catalog.tier(request.planCode());
					boolean upgrade = to > from
							|| (to == from && request.period() == BillingPeriod.YEARLY && sub.period() == BillingPeriod.MONTHLY);
					Map<String, Object> body = new HashMap<>();
					body.put("plan_id", price.razorpayPlanId());
					body.put("schedule_change_at", upgrade ? "now" : "cycle_end");
					if (owner.type() == OwnerType.BUSINESS) {
						body.put("quantity", sub.seats());
					}
					return this.razorpay.updateSubscription(sub.externalId(), body).thenReturn(this.mapper.toSubscription(sub));
				}));
	}

	/**
	 * The subscription to show: the newest that isn't an unpaid checkout and whose plan hasn't
	 * ended yet.
	 */
	private Mono<Subscription> current(Owner owner) {
		Query query = ofOwner(owner).addCriteria(Criteria.where("status").nin(Status.CREATED, Status.EXPIRED).and("planEndedAt").isNull())
			.with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(1);
		return this.mongo.findOne(query, Subscription.class).flatMap(this::beforeItsStart);
	}

	/**
	 * A Personal plan change that starts at the next renewal, as the user has it until then: a higher
	 * plan is already theirs, a lower one leaves the old subscription's plan. Others unchanged.
	 */
	private Mono<Subscription> beforeItsStart(Subscription sub) {
		if (sub.ownerType() != OwnerType.USER || sub.replacesSubscriptionId() == null) {
			return Mono.just(sub);
		}
		Subscription itself = (sub.status() == Status.AUTHENTICATED) ? sub.withStatus(Status.ACTIVE) : sub;
		return this.mongo.findById(sub.replacesSubscriptionId(), Subscription.class)
			.filter(old -> old.planEndedAt() == null && this.catalog.tier(old.planCode()) > this.catalog.tier(sub.planCode()))
			.map(old -> old.withCancelAtPeriodEnd(sub.cancelAtPeriodEnd()))
			.defaultIfEmpty(itself);
	}

	/**
	 * The user's own subscription behind their current plan, a paid one before a complimentary one;
	 * empty on Free and for a Business member (their Business pays).
	 */
	public Mono<Subscription> givingPlan(User user) {
		String plan = this.catalog.canonicalCode(user.planCode());
		Query held = ofOwner(new Owner(OwnerType.USER, user.id())).addCriteria(Criteria.where("planEndedAt").isNull()
			.and("status").nin(Status.CREATED, Status.HALTED, Status.EXPIRED))
			.with(Sort.by(Sort.Direction.DESC, "createdAt"));
		return this.mongo.find(held, Subscription.class)
			.filter(sub -> this.catalog.canonicalCode(sub.planCode()).equals(plan))
			.collectList()
			.flatMap(subs -> Mono.justOrEmpty(subs.stream()
				.filter(sub -> sub.source() != Subscription.Source.COMPLIMENTARY)
				.findFirst()
				.or(() -> subs.stream().findFirst())));
	}

	private Mono<Subscription> subscribed(Owner owner) {
		return latest(owner, SUBSCRIBED);
	}

	/** The newest in one of {@code statuses}, never one that an approved replacement took over from. */
	private Mono<Subscription> latest(Owner owner, Set<Status> statuses) {
		return this.mongo.findOne(razorpayOf(owner).addCriteria(Criteria.where("status").in(statuses)
				.and("replacedBySubscriptionId").isNull())
			.with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(1), Subscription.class);
	}

	private Flux<Subscription> subscriptions(Owner owner, Set<Status> statuses) {
		return this.mongo.find(razorpayOf(owner).addCriteria(Criteria.where("status").in(statuses)), Subscription.class);
	}

	// Effects

	/**
	 * ACTIVE with the period end, once: only the call that changes the status applies the plan
	 * (and, from CREATED, sends plan-activated). Otherwise only the period end moves.
	 */
	Mono<Void> activate(Subscription sub, Instant periodEnd) {
		return activate(sub, periodEnd, Criteria.where("status").ne(Status.ACTIVE));
	}

	/** Activates only while the stored status still matches {@code from} (a webhook may have changed it meanwhile). */
	private Mono<Void> activate(Subscription sub, Instant periodEnd, Criteria from) {
		Update update = new Update().set("status", Status.ACTIVE).set("updatedAt", this.clock.instant());
		if (periodEnd != null) {
			update.set("currentPeriodEnd", periodEnd);
		}
		return this.mongo.findAndModify(byId(sub.id()).addCriteria(from), update, FindAndModifyOptions.options().returnNew(false), Subscription.class)
			.map(Optional::of)
			.defaultIfEmpty(Optional.empty())
			.flatMap(before -> before.isPresent()
					? applyPlan(sub.withStatus(Status.ACTIVE)).doOnSuccess(_ -> {
						if (before.get().status() == Status.CREATED) {
							email(BillingEmailEvent.Kind.PLAN_ACTIVATED, sub.id(), null, null);
						}
					})
					: (periodEnd == null) ? Mono.empty()
							: this.mongo.updateFirst(byId(sub.id()).addCriteria(Criteria.where("status").is(Status.ACTIVE)),
									new Update().set("currentPeriodEnd", periodEnd), Subscription.class)
								.then());
	}

	/** The best plan the subscription's owner holds, on the owner; a GRACE or RESTRICTED Business is ACTIVE again. */
	private Mono<Void> applyPlan(Subscription sub) {
		if (sub.ownerType() == OwnerType.USER) {
			return applyUserPlan(sub.ownerId()).then();
		}
		return liveBusiness(sub.ownerId()).flatMap(this::applyHeldPlan).then();
	}

	/** PENDING (Razorpay retries): a Personal user keeps the plan; an ACTIVE Business becomes GRACE (no effect on members). */
	Mono<Void> pending(Subscription sub, Instant nextChargeAt) {
		return setStatus(sub, Status.PENDING)
			.then((sub.ownerType() == OwnerType.BUSINESS) ? this.mongo.updateFirst(Query.query(Criteria.where("_id").is(sub.ownerId())
				.and("status").is(Business.Status.ACTIVE)), new Update().set("status", Business.Status.GRACE), Business.class).then()
					: Mono.<Void>empty())
			.doOnSuccess(_ -> paymentFailed(sub, nextChargeAt, false));
	}

	/**
	 * HALTED (retries exhausted): a Personal user goes back to free; a Business becomes RESTRICTED
	 * and its members get business-free limits, keeping its plan and seats for when payment resumes,
	 * unless another subscription still gives it a plan (then no email either).
	 */
	Mono<Void> halted(Subscription sub, Instant nextChargeAt) {
		if (sub.ownerType() == OwnerType.USER) {
			return setStatus(sub, Status.HALTED).then(userBackToFree(sub, true));
		}
		Query restrictable = Query.query(Criteria.where("_id").is(sub.ownerId())
			.and("status").in(Business.Status.ACTIVE, Business.Status.GRACE));
		return setStatus(sub, Status.HALTED)
			.then(liveBusiness(sub.ownerId()).flatMap(this::applyHeldPlan).hasElement())
			.filter(held -> !held)
			.flatMap(_ -> this.mongo.updateFirst(restrictable, new Update().set("status", Business.Status.RESTRICTED), Business.class)
				.flatMap(result -> (result.getModifiedCount() > 0)
						? this.business.setMembersPlan(sub.ownerId(), BusinessService.RESTRICTED_PLAN) : Mono.<Void>empty())
				.doOnSuccess(_ -> paymentFailed(sub, nextChargeAt, true)));
	}

	/** CANCELLED or COMPLETED: the plan ends now when the paid period is over, else the hourly job ends it. */
	Mono<Void> ended(Subscription sub, Status status, Instant periodEnd) {
		Update update = new Update().set("status", status).set("updatedAt", this.clock.instant());
		if (periodEnd != null) {
			update.set("currentPeriodEnd", periodEnd);
		}
		Instant end = (periodEnd != null) ? periodEnd : sub.currentPeriodEnd();
		return this.mongo.updateFirst(byId(sub.id()), update, Subscription.class)
			.then((end == null || !end.isAfter(this.clock.instant())) ? endPlan(sub, true) : Mono.empty());
	}

	/**
	 * Takes the plan away once ({@code planEndedAt}): the owner gets the plan of another
	 * subscription that still gives one, else free. Deleted owners are left alone. A replaced
	 * subscription never takes the plan away: its replacement does when it ends.
	 */
	Mono<Void> endPlan(Subscription sub, boolean notify) {
		Query notEnded = Query.query(Criteria.where("_id").is(sub.id()).and("planEndedAt").isNull());
		return this.mongo.updateFirst(notEnded, new Update().set("planEndedAt", this.clock.instant()), Subscription.class)
			.flatMap(result -> {
				if (result.getModifiedCount() == 0) {
					return Mono.empty();
				}
				if (sub.ownerType() == OwnerType.USER) {
					return userBackToFree(sub, notify);
				}
				if (sub.replacedBySubscriptionId() != null) {
					return Mono.empty();
				}
				return liveBusiness(sub.ownerId())
					.flatMap(b -> applyHeldPlan(b)
						.switchIfEmpty(Mono.defer(() -> this.business.applyPlan(paymentRecovered(b),
								this.catalog.freePlanCode(User.Edition.BUSINESS), b.seats())
							.doOnSuccess(_ -> {
								if (notify) {
									email(BillingEmailEvent.Kind.BACK_TO_FREE, sub.id(), null, sub.planCode());
								}
							}))))
					.then();
			});
	}

	/** {@code subscription.updated}: plan, period and seats from Razorpay; applied when the subscription is paying. */
	Mono<Void> updated(Subscription sub, JsonNode entity) {
		if (unstartedReplacement(sub)) {
			return Mono.empty(); // its quantity counts from the first charge
		}
		String planId = entity.path("plan_id").asString("");
		int quantity = Math.max(1, entity.path("quantity").asInt(sub.seats()));
		return this.mongo.findOne(Query.query(Criteria.where("razorpayPlanId").is(planId)), PlanPrice.class)
			.map(Optional::of)
			.defaultIfEmpty(Optional.empty())
			.flatMap(price -> {
				String planCode = price.map(PlanPrice::planCode).orElse(sub.planCode());
				BillingPeriod period = price.map(PlanPrice::period).orElse(sub.period());
				Subscription after = sub.withPlanCode(planCode).withRazorpayPlanId(planId.isEmpty() ? sub.razorpayPlanId() : planId)
					.withPeriod(period).withSeats((sub.ownerType() == OwnerType.BUSINESS) ? quantity : sub.seats());
				Update update = new Update().set("planCode", after.planCode()).set("razorpayPlanId", after.razorpayPlanId())
					.set("period", after.period()).set("seats", after.seats()).set("updatedAt", this.clock.instant());
				if (sub.scheduledSeats() != null && sub.scheduledSeats() == after.seats()) {
					update.unset("scheduledSeats").unset("scheduledAt");
				}
				Instant periodEnd = epoch(entity.path("current_end"));
				if (periodEnd != null) {
					update.set("currentPeriodEnd", periodEnd);
				}
				Mono<Void> apply = SUBSCRIBED.contains(sub.status()) ? applyPlan(after) : Mono.empty();
				return this.mongo.updateFirst(byId(sub.id()), update, Subscription.class)
					.then(apply)
					.doOnSuccess(_ -> {
						if (!planCode.equals(sub.planCode())) {
							email(BillingEmailEvent.Kind.PLAN_CHANGED, sub.id(), null, sub.planCode());
						}
					});
			});
	}

	/** Stores a charge once; a new one sends the receipt, then gets its invoice link (or the hourly job fetches it). */
	Mono<Void> storePayment(Subscription sub, JsonNode payment, Payment.Kind kind) {
		if (!payment.has("id")) {
			return Mono.empty();
		}
		Payment stored = new Payment(Ids.newId(), (sub == null) ? null : sub.id(), (sub == null) ? null : sub.ownerType(),
				(sub == null) ? null : sub.ownerId(), payment.path("id").asString(), nullIfBlank(payment.path("invoice_id").asString("")),
				payment.path("amount").asLong(), payment.path("currency").asString(""), payment.path("status").asString(""),
				Optional.ofNullable(epoch(payment.path("created_at"))).orElse(this.clock.instant()),
				nullIfBlank(payment.path("method").asString("")), null, kind);
		return this.mongo.insert(stored)
			.doOnSuccess(saved -> {
				if (sub != null && "captured".equals(saved.status())) {
					email(BillingEmailEvent.Kind.PAYMENT_RECEIPT, sub.id(), saved.id(), null);
				}
			})
			.onErrorResume(DuplicateKeyException.class, _ -> Mono.empty())
			.filter(saved -> "captured".equals(saved.status()) && saved.razorpayInvoiceId() != null)
			.flatMap(this::fetchInvoiceUrl);
	}

	/** Stores the invoice's page on the payment; a failure is only logged. */
	private Mono<Void> fetchInvoiceUrl(Payment payment) {
		return this.razorpay.fetchInvoice(payment.razorpayInvoiceId())
			.mapNotNull(invoice -> nullIfBlank(invoice.path("short_url").asString("")))
			.flatMap(url -> this.mongo.updateFirst(byId(payment.id()), new Update().set("invoiceUrl", url), Payment.class))
			.then()
			.onErrorResume(error -> {
				log.warn("Could not fetch the invoice link of payment {}: {}", payment.id(), error.getClass().getSimpleName());
				return Mono.empty();
			});
	}

	/** Hourly: invoice links still missing on charges of the last 30 days (at most 100 per run, newest first). */
	public Mono<Void> fetchMissingInvoiceUrls() {
		Query missing = Query.query(Criteria.where("invoiceUrl").isNull().and("razorpayInvoiceId").ne(null).and("status").is("captured")
			.and("paidAt").gte(this.clock.instant().minus(Duration.ofDays(30))))
			.with(Sort.by(Sort.Direction.DESC, "paidAt")).limit(100);
		return this.mongo.find(missing, Payment.class).concatMap(this::fetchInvoiceUrl).then();
	}

	// Replacement subscriptions (seat changes with UPI or a bank mandate, and plan changes on the website)

	private static boolean unstartedReplacement(Subscription sub) {
		return sub.replacesSubscriptionId() != null && (sub.status() == Status.CREATED || sub.status() == Status.AUTHENTICATED);
	}

	private static boolean neverApproved(Subscription sub) {
		return sub.replacesSubscriptionId() != null && (sub.status() == Status.CREATED || sub.status() == Status.EXPIRED);
	}

	/** Whether cancelling a replaced subscription waits for the end of its cycle (one that never started has none). */
	private boolean replacedMidCycle(Subscription sub) {
		return sub.replacedBySubscriptionId() != null && sub.status() != Status.AUTHENTICATED && sub.currentPeriodEnd() != null
				&& sub.currentPeriodEnd().isAfter(this.clock.instant());
	}

	private static Query waitingReplacements(Owner owner) {
		return razorpayOf(owner).addCriteria(Criteria.where("status").is(Status.CREATED).and("replacesSubscriptionId").ne(null));
	}

	/**
	 * The payer approved a replacement: from now on it gives the plan, with more seats at once or
	 * the old ones until its first charge, and the old subscription is cancelled at cycle end. Safe
	 * to repeat: only the call that changes the status cancels and audits. The old one is marked
	 * first, with {@code cancelRetryAt}, so a crash part-way never leaves both charging.
	 */
	private Mono<Void> approve(Subscription replacement) {
		if (replacement.status() != Status.CREATED) {
			return applyPlan(replacement);
		}
		Instant now = this.clock.instant();
		int seats = replacement.pendingSeats();
		return this.mongo.findById(replacement.replacesSubscriptionId(), Subscription.class).flatMap(old -> {
			boolean fewer = seats < old.seats();
			boolean charging = SUBSCRIBED.contains(old.status()) || old.status() == Status.HALTED;
			Update replaced = new Update().set("replacedBySubscriptionId", replacement.id()).set("cancelAtPeriodEnd", true).set("updatedAt", now);
			if (charging) {
				replaced.set("cancelRetryAt", now);
			}
			Update live = new Update().set("status", Status.AUTHENTICATED).set("seats", fewer ? old.seats() : seats).set("updatedAt", now)
				.unset("pendingSeats");
			if (fewer) {
				live.set("scheduledSeats", seats).set("scheduledAt", replacement.currentPeriodEnd());
			}
			return this.mongo.updateFirst(byId(old.id()).addCriteria(Criteria.where("replacedBySubscriptionId").ne(replacement.id())), replaced,
					Subscription.class)
				.then(this.mongo.findAndModify(byId(replacement.id()).addCriteria(Criteria.where("status").is(Status.CREATED)), live,
						FindAndModifyOptions.options().returnNew(true), Subscription.class))
				.flatMap(approved -> applyPlan(approved)
					.doOnSuccess(_ -> {
						if (this.catalog.tier(approved.planCode()) > this.catalog.tier(old.planCode())) {
							email(BillingEmailEvent.Kind.PLAN_CHANGED, approved.id(), null, old.planCode());
						}
					})
					.then(charging ? cancelReplaced(old.withReplacedBySubscriptionId(replacement.id())) : Mono.empty())
					.then(liveBusiness(approved.ownerId()))
					.flatMap(b -> auditSeats(b, approved.requestedByUserId(), old, seats)));
		});
	}

	/** Never fails: {@code cancelRetryAt} stays set for the hourly job. */
	private Mono<Void> cancelReplaced(Subscription old) {
		return this.razorpay.cancelSubscription(old.externalId(), replacedMidCycle(old))
			.then(this.mongo.updateFirst(byId(old.id()), new Update().unset("cancelRetryAt"), Subscription.class))
			.then()
			.onErrorResume(error -> {
				log.warn("Could not cancel replaced subscription {}; the hourly job retries: {}", old.externalId(),
						error.getClass().getSimpleName());
				return Mono.empty();
			});
	}

	/** The subscription as stored, a replacement approved first (its approval event may be late or missed). */
	private Mono<Subscription> approved(Subscription sub) {
		return (unstartedReplacement(sub) && sub.status() == Status.CREATED)
				? approve(sub).then(this.mongo.findById(sub.id(), Subscription.class)) : Mono.just(sub);
	}

	/** Stores what approving charged for extra seats: the event's payment, else the one Razorpay's invoices name. */
	private Mono<Void> storeTopUp(Subscription replacement, JsonNode payment) {
		if (payment.has("id")) {
			return storeTopUp(replacement, payment.path("id").asString());
		}
		return (replacement.upfrontAmount() == null) ? Mono.empty()
				: this.razorpay.subscriptionInvoices(replacement.externalId())
					.map(invoice -> invoice.path("payment_id").asString(""))
					.filter(id -> !id.isBlank())
					.concatMap(id -> storeTopUp(replacement, id))
					.then()
					.onErrorResume(error -> topUpMissing(replacement, error));
	}

	private Mono<Void> storeTopUp(Subscription replacement, String razorpayPaymentId) {
		return (replacement.upfrontAmount() == null) ? Mono.empty()
				: this.razorpay.fetchPayment(razorpayPaymentId)
					.filter(payment -> "captured".equals(payment.path("status").asString("")))
					.flatMap(payment -> storePayment(replacement, payment, Payment.Kind.SEAT_TOPUP))
					.onErrorResume(error -> topUpMissing(replacement, error));
	}

	/** The seats are approved either way, so a payment that can't be read never fails the request. */
	private static Mono<Void> topUpMissing(Subscription replacement, Throwable error) {
		log.warn("Could not store the seat top-up of subscription {}: {}", replacement.externalId(), error.getClass().getSimpleName());
		return Mono.empty();
	}

	/** Drops the owner's replacements still waiting for approval, or applies one approved meanwhile. */
	private Mono<Void> settleReplacements(Owner owner) {
		return this.mongo.find(waitingReplacements(owner), Subscription.class).concatMap(this::settle).then();
	}

	/** Hourly: the same for those older than 24 hours or whose start has passed. */
	public Mono<Void> settleStaleReplacements() {
		Instant now = this.clock.instant();
		Query stale = Query.query(Criteria.where("status").is(Status.CREATED).and("replacesSubscriptionId").ne(null)
			.orOperator(Criteria.where("createdAt").lt(now.minus(APPROVAL_TIME)), Criteria.where("currentPeriodEnd").lt(now)));
		return this.mongo.find(stale, Subscription.class)
			.concatMap(sub -> settle(sub).onErrorResume(error -> {
				log.warn("Could not drop replacement subscription {}: {}", sub.externalId(), error.getClass().getSimpleName());
				return Mono.empty();
			}))
			.then();
	}

	private Mono<Void> settle(Subscription replacement) {
		return this.razorpay.fetchSubscription(replacement.externalId()).flatMap(found -> {
			String status = found.path("status").asString("");
			if (Set.of("authenticated", "active").contains(status)) {
				// Once active, its invoices are renewals too, so the top-up can't be told apart.
				return approve(replacement).then("active".equals(status) ? Mono.empty() : storeTopUp(replacement, MissingNode.getInstance()));
			}
			Mono<Void> cancelled = Set.of("cancelled", "completed", "expired").contains(status) ? Mono.empty()
					: this.razorpay.cancelSubscription(replacement.externalId(), false).then();
			return cancelled.then(this.mongo.updateFirst(byId(replacement.id()).addCriteria(Criteria.where("status").is(Status.CREATED)),
					new Update().set("status", Status.EXPIRED).set("updatedAt", this.clock.instant()), Subscription.class)).then();
		});
	}

	/**
	 * A charge: ACTIVE until {@code periodEnd}. When that starts a new period, a Business gets the
	 * charged quantity as its seats (a scheduled change, or a replacement's first charge).
	 */
	private Mono<Void> renew(Subscription sub, JsonNode entity, Instant periodEnd) {
		boolean newPeriod = periodEnd != null && (sub.currentPeriodEnd() == null || periodEnd.isAfter(sub.currentPeriodEnd()));
		int expected = (sub.scheduledSeats() != null) ? sub.scheduledSeats() : sub.seats();
		int seats = (newPeriod && sub.ownerType() == OwnerType.BUSINESS) ? Math.max(1, entity.path("quantity").asInt(expected)) : sub.seats();
		if (!newPeriod || (seats == sub.seats() && sub.scheduledSeats() == null)) {
			return activate(sub, periodEnd);
		}
		Subscription after = sub.withSeats(seats);
		return this.mongo.updateFirst(byId(sub.id()), new Update().set("seats", seats).unset("scheduledSeats").unset("scheduledAt")
			.set("updatedAt", this.clock.instant()), Subscription.class)
			.then(activate(after, periodEnd))
			// activate() applies the plan only when the status changes.
			.then((sub.status() == Status.ACTIVE) ? applyPlan(after) : Mono.empty());
	}

	// Webhook events

	/**
	 * Applies one Razorpay event (already stored and signature-checked). An unknown subscription
	 * is an error, which the caller records on the event.
	 */
	Mono<Void> handleEvent(String type, JsonNode event) {
		JsonNode entity = event.path("payload").path("subscription").path("entity");
		JsonNode payment = event.path("payload").path("payment").path("entity");
		String externalId = entity.path("id").asString(payment.path("subscription_id").asString(""));
		Mono<Subscription> sub = this.mongo.findOne(Query.query(Criteria.where("externalId").is(externalId)), Subscription.class);
		if ("payment.failed".equals(type)) {
			return sub.map(Optional::of).defaultIfEmpty(Optional.empty()).flatMap(found -> storePayment(found.orElse(null), payment,
					Payment.Kind.SUBSCRIPTION));
		}
		Instant periodEnd = epoch(entity.path("current_end"));
		return sub.switchIfEmpty(Mono.error(() -> new IllegalStateException("Unknown subscription " + externalId)))
			.flatMap(found -> switch (type) {
				case "subscription.authenticated" -> unstartedReplacement(found) ? approve(found).then(storeTopUp(found, payment)) : Mono.empty();
				// Without a cycle, a replacement was only approved: the payment is for extra seats.
				case "subscription.activated", "subscription.charged" -> (unstartedReplacement(found) && periodEnd == null)
						? approve(found).then(storeTopUp(found, payment))
						: approved(found).flatMap(stored -> renew(stored, entity, periodEnd))
							.then("subscription.charged".equals(type) ? storePayment(found, payment, Payment.Kind.SUBSCRIPTION) : Mono.empty());
				case "subscription.pending" -> approved(found).flatMap(stored -> pending(stored, epoch(entity.path("charge_at"))));
				case "subscription.halted" -> approved(found).flatMap(stored -> halted(stored, epoch(entity.path("charge_at"))));
				case "subscription.cancelled" -> neverApproved(found) ? setStatus(found, Status.EXPIRED)
						: ended(found, Status.CANCELLED, periodEnd);
				case "subscription.completed" -> neverApproved(found) ? setStatus(found, Status.EXPIRED)
						: ended(found, Status.COMPLETED, periodEnd);
				case "subscription.updated" -> updated(found, entity);
				default -> Mono.empty();
			});
	}

	// RevenueCat

	/** What a webhook event adds to a refresh (null for the app sync and the hourly job). */
	public record StoreEvent(String type, String cancelReason, Instant graceEndsAt) {
	}

	/** {@code POST /v1/billing/revenuecat/sync}: refreshes the caller, then answers like the subscription view. */
	public Mono<SubscriptionResponse> revenueCatSync(String userId) {
		log.info("RevenueCat sync requested: userId={}", userId);
		return personalUser(userId).then(this.rateLimiter.check("rc-sync:" + userId, 20, Duration.ofHours(1)))
			.then(refreshRevenueCat(userId, null))
			.then(personalSubscription(userId))
			.doOnSuccess(sub -> log.info("RevenueCat sync completed: userId={}, plan={}, status={}", userId,
					sub != null ? sub.planCode() : "NONE", sub != null ? sub.status() : "NONE"))
			.doOnError(err -> log.error("RevenueCat sync failed: userId={}, error={}", userId, err.getMessage(), err));
	}

	/**
	 * Reads the user's subscriptions from RevenueCat (never the event body), keeps one REVENUECAT
	 * subscription per user, applies the one-paid-source plan and, for a webhook event, sends its
	 * email. Missing, deleted and Business users are skipped. A RevenueCat failure fails the
	 * refresh before anything changes.
	 */
	public Mono<Void> refreshRevenueCat(String userId, StoreEvent event) {
		String eventType = (event != null) ? event.type() : "SYNC";
		log.info("RevenueCat refresh started: userId={}, eventType={}", userId, eventType);
		Query personal = Query.query(Criteria.where("_id").is(userId).and("status").ne(User.Status.DELETED)
			.and("edition").ne(User.Edition.BUSINESS));
		Query mine = Query.query(Criteria.where("externalId").is("revenuecat:" + userId));
		return this.mongo.exists(personal, User.class)
			.doOnNext(isPersonal -> {
				if (!isPersonal) {
					log.info("RevenueCat refresh skipped (not an active personal user): userId={}", userId);
				}
			})
			.filter(Boolean::booleanValue)
			.flatMap(_ -> this.revenueCat.subscriptions(userId))
			.flatMap(items -> this.mongo.findOne(mine, Subscription.class)
				.map(Optional::of)
				.defaultIfEmpty(Optional.empty())
				.flatMap(stored -> {
					StoreAccess access = storeAccess(userId, items);
					if (access == null && stored.isEmpty()) {
						log.info("RevenueCat refresh: no active store access and no stored subscription, userId={}", userId);
						return applyUserPlan(userId).then();
					}
					return this.mongo.findAndModify(mine, storeUpdate(userId, access, stored.orElse(null), event),
							FindAndModifyOptions.options().upsert(true).returnNew(true), Subscription.class)
						.flatMap(after -> applyUserPlan(userId)
							.doOnSuccess(change -> {
								log.info("RevenueCat refresh updated subscription: userId={}, subId={}, planCode={}, status={}",
										userId, after.id(), after.planCode(), after.status());
								storeEmail(event, stored.orElse(null), after, change);
							}))
						.then();
				}))
			.doOnError(err -> log.error("RevenueCat refresh failed: userId={}, eventType={}, error={}",
					userId, eventType, err.getMessage(), err));
	}

	/** The best subscription that gives access, with its plan (highest tier); null when none. */
	private record StoreAccess(String planCode, JsonNode subscription) {
	}

	private StoreAccess storeAccess(String userId, List<JsonNode> items) {
		StoreAccess best = null;
		for (JsonNode item : items) {
			boolean givesAccess = item.path("gives_access").asBoolean(false);
			if (!givesAccess) {
				log.info("RevenueCat subscription item skipped (gives_access=false): userId={}, status={}, productId={}",
						userId, item.path("status").asString(""), item.path("product_id").asString(""));
				continue;
			}
			for (JsonNode entitlement : item.path("entitlements").path("items").valueStream().toList()) {
				String lookupKey = entitlement.path("lookup_key").asString("");
				String plan = this.revenueCatProperties.entitlements().get(lookupKey);
				log.info("RevenueCat entitlement candidate: userId={}, lookupKey={}, mappedPlan={}", userId, lookupKey, plan);
				if (plan != null && (best == null || this.catalog.tier(plan) > this.catalog.tier(best.planCode()))) {
					best = new StoreAccess(plan, item);
				}
			}
		}
		log.info("RevenueCat storeAccess resolved: userId={}, itemCount={}, matchedPlan={}",
				userId, items.size(), best != null ? best.planCode() : "NONE");
		return best;
	}

	private Update storeUpdate(String userId, StoreAccess access, Subscription stored, StoreEvent event) {
		Instant now = this.clock.instant();
		String type = (event == null) ? "" : event.type();
		Update update = new Update().set("updatedAt", now)
			.setOnInsert("_id", Ids.newId())
			.setOnInsert("ownerType", OwnerType.USER)
			.setOnInsert("ownerId", userId)
			.setOnInsert("source", Subscription.Source.REVENUECAT)
			.setOnInsert("seats", 1)
			.set("lifetime", false)
			.setOnInsert("createdAt", now);
		if (access == null) {
			update.set("status", Status.EXPIRED).set("cancelAtPeriodEnd", true);
			if (stored == null || stored.planEndedAt() == null) {
				update.set("planEndedAt", now);
			}
			return update;
		}
		JsonNode sub = access.subscription();
		String apiStatus = sub.path("status").asString("");
		Status status = "BILLING_ISSUE".equals(type) ? Status.BILLING_ISSUE
				: "RENEWAL".equals(type) ? Status.ACTIVE
						: ("in_billing_retry".equals(apiStatus) || "in_grace_period".equals(apiStatus)) ? Status.BILLING_ISSUE
								: Status.ACTIVE;
		boolean renews = RENEWS.contains(sub.path("auto_renewal_status").asString("")) && !"CANCELLATION".equals(type);
		Instant endsAt = epochMillis(sub.path("ends_at"));
		return update.set("planCode", access.planCode())
			.set("status", status)
			.set("cancelAtPeriodEnd", !renews)
			.set("currentPeriodEnd", (endsAt != null) ? endsAt : epochMillis(sub.path("current_period_ends_at")))
			.set("store", nullIfBlank(sub.path("store").asString("").toUpperCase(Locale.ROOT)))
			.set("productId", nullIfBlank(sub.path("product_id").asString("")))
			.set("managementUrl", nullIfBlank(sub.path("management_url").asString("")))
			.unset("planEndedAt");
	}

	/** At most one email per webhook event; none for the sync and the job. */
	private void storeEmail(StoreEvent event, Subscription before, Subscription after, PlanChange change) {
		if (event == null) {
			return;
		}
		boolean active = after.status() != Status.EXPIRED;
		boolean refund = "CUSTOMER_SUPPORT".equals(event.cancelReason());
		boolean endedOnFree = change != null && change.endedOnFree();
		switch (event.type()) {
			case "INITIAL_PURCHASE" -> {
				if (active) {
					email(BillingEmailEvent.Kind.PLAN_ACTIVATED, after.id(), null, null);
				}
			}
			case "CANCELLATION" -> {
				if (refund) {
					if (endedOnFree) {
						email(BillingEmailEvent.Kind.BACK_TO_FREE, after.id(), null, change.before());
					}
				}
				else if (active) {
					email(BillingEmailEvent.Kind.SUBSCRIPTION_CANCELLED, after.id(), null, null);
				}
			}
			case "BILLING_ISSUE" -> this.events.publishEvent(new BillingEmailEvent(BillingEmailEvent.Kind.STORE_BILLING_ISSUE,
					after.id(), null, null, event.graceEndsAt(), false));
			case "EXPIRATION" -> {
				if (endedOnFree) {
					email(BillingEmailEvent.Kind.BACK_TO_FREE, after.id(), null, change.before());
				}
			}
			default -> {
				if (active && before != null && before.status() != Status.EXPIRED && !after.planCode().equals(before.planCode())) {
					email(BillingEmailEvent.Kind.PLAN_CHANGED, after.id(), null, before.planCode());
				}
			}
		}
	}

	/** Whether the user's store subscription still renews (it can't be cancelled from here). */
	public Mono<Boolean> storeSubscriptionRenews(String userId) {
		return this.mongo.exists(ofOwner(new Owner(OwnerType.USER, userId)).addCriteria(Criteria.where("source")
			.is(Subscription.Source.REVENUECAT).and("status").in(STORE_PAYING).and("cancelAtPeriodEnd").is(false)),
				Subscription.class);
	}

	/** Hourly: refreshes RevenueCat subscriptions whose period end passed (never a blind downgrade). */
	public Mono<Void> refreshExpiredStoreSubscriptions() {
		Query due = Query.query(Criteria.where("source").is(Subscription.Source.REVENUECAT).and("status").ne(Status.EXPIRED)
			.and("currentPeriodEnd").lt(this.clock.instant()));
		return this.mongo.find(due, Subscription.class)
			.concatMap(sub -> refreshRevenueCat(sub.ownerId(), null).onErrorResume(error -> {
				log.warn("Could not refresh store subscription {}: {}", sub.id(), error.getClass().getSimpleName());
				return Mono.empty();
			}))
			.then();
	}

	// Deletion and the hourly job

	/**
	 * Cancels at once every subscription of a deleted user or Business that Razorpay may still
	 * charge, and marks it CANCELLED; a failed call sets {@code cancelRetryAt} for the hourly job.
	 * Never fails, so the deletion goes ahead.
	 */
	public Mono<Void> cancelForDeletion(OwnerType ownerType, String ownerId) {
		Instant now = this.clock.instant();
		return subscriptions(new Owner(ownerType, ownerId), LIVE)
			.concatMap(sub -> this.mongo.updateFirst(byId(sub.id()), new Update().set("status", Status.CANCELLED)
				.set("planEndedAt", now).set("cancelAtPeriodEnd", false).set("updatedAt", now), Subscription.class)
				.then((sub.status() == Status.CREATED) ? Mono.empty() : this.razorpay.cancelSubscription(sub.externalId(), false).then())
				.onErrorResume(error -> {
					log.warn("Could not cancel subscription {} of a deleted owner; the hourly job retries: {}", sub.externalId(),
							error.getClass().getSimpleName());
					return this.mongo.updateFirst(byId(sub.id()), new Update().set("cancelRetryAt", now), Subscription.class).then();
				}))
			.then()
			.onErrorResume(error -> {
				log.warn("Could not cancel the subscriptions of a deleted {}: {}", ownerType, error.getClass().getSimpleName());
				return Mono.empty();
			});
	}

	/**
	 * After {@code payment} was fully refunded: when it is the latest captured charge (seat top-ups
	 * don't count) of a subscription that is still ACTIVE, PENDING or HALTED, cancels it at once, with
	 * a replacement that hasn't started, and ends its plan. A failed cancel sets
	 * {@code cancelRetryAt} for the hourly job. True when it ended the plan.
	 */
	Mono<Boolean> endRefunded(Payment payment) {
		Query latestCharge = Query.query(Criteria.where("subscriptionId").is(payment.subscriptionId()).and("status").is("captured")
			.and("kind").ne(Payment.Kind.SEAT_TOPUP))
			.with(Sort.by(Sort.Direction.DESC, "paidAt", "_id")).limit(1);
		Query live = Query.query(Criteria.where("_id").is(payment.subscriptionId()).and("source").is(Subscription.Source.RAZORPAY)
			.and("status").in(Status.ACTIVE, Status.PENDING, Status.HALTED));
		return this.mongo.findOne(latestCharge, Payment.class)
			.filter(latest -> latest.id().equals(payment.id()))
			.flatMap(_ -> this.mongo.findOne(live, Subscription.class))
			.flatMap(sub -> cancelRefunded(sub)
				.then((sub.replacedBySubscriptionId() == null) ? Mono.<Void>empty()
						: subscriptions(new Owner(sub.ownerType(), sub.ownerId()), EnumSet.of(Status.AUTHENTICATED))
							.concatMap(next -> cancelRefunded(next).then(endPlan(next, true)))
							.then())
				.then(endPlan(sub, true))
				.thenReturn(true))
			.defaultIfEmpty(false);
	}

	/**
	 * After an upgrade's payment was refunded: cancels it at once, before its first renewal. The
	 * subscription it replaced gives its plan again until its paid period ends, and doesn't renew.
	 */
	Mono<Void> endUpgrade(Subscription upgrade) {
		return cancelRefunded(upgrade).then(endPlan(upgrade, true));
	}

	private Mono<Void> cancelRefunded(Subscription sub) {
		return this.razorpay.cancelSubscription(sub.externalId(), false)
			.thenReturn(new Update())
			.onErrorResume(error -> {
				log.warn("Could not cancel refunded subscription {}; the hourly job retries: {}", sub.externalId(),
						error.getClass().getSimpleName());
				return Mono.just(new Update().set("cancelRetryAt", this.clock.instant()));
			})
			.flatMap(changed -> this.mongo.updateFirst(byId(sub.id()), changed.set("status", Status.CANCELLED)
				.set("cancelAtPeriodEnd", false).set("updatedAt", this.clock.instant()), Subscription.class))
			.then();
	}

	/** Ends plans of CANCELLED or COMPLETED subscriptions whose paid period is over (a missed webhook). */
	public Mono<Void> endExpiredPlans() {
		Query expired = Query.query(Criteria.where("source").is(Subscription.Source.RAZORPAY)
			.and("status").in(Status.CANCELLED, Status.COMPLETED).and("planEndedAt").isNull()
			.and("currentPeriodEnd").lt(this.clock.instant()));
		return this.mongo.find(expired, Subscription.class)
			.concatMap(sub -> endPlan(sub, true).onErrorResume(error -> {
				log.warn("Could not end the plan of subscription {}: {}", sub.id(), error.toString());
				return Mono.empty();
			}))
			.then();
	}

	/** Retries cancels that failed (a replaced subscription's at cycle end, others at once); a subscription Razorpay already shows as ended counts as done. */
	public Mono<Void> retryCancels() {
		return this.mongo.find(Query.query(Criteria.where("cancelRetryAt").ne(null)), Subscription.class)
			.concatMap(sub -> this.razorpay.cancelSubscription(sub.externalId(), replacedMidCycle(sub)).then()
				.onErrorResume(error -> this.razorpay.fetchSubscription(sub.externalId())
					.filter(found -> Set.of("cancelled", "completed", "expired").contains(found.path("status").asString("")))
					.switchIfEmpty(Mono.error(error))
					.then())
				.then(this.mongo.updateFirst(byId(sub.id()), new Update().unset("cancelRetryAt"), Subscription.class))
				.then()
				.onErrorResume(error -> {
					log.warn("Cancel of subscription {} failed again: {}", sub.externalId(), error.getClass().getSimpleName());
					return Mono.empty();
				}))
			.then();
	}

	// Helpers

	/** Cancels at once (a HALTED subscription before a new checkout or on cancel). */
	private Mono<Void> cancelNow(Subscription sub) {
		return this.razorpay.cancelSubscription(sub.externalId(), false)
			.then(this.mongo.updateFirst(byId(sub.id()), new Update().set("status", Status.CANCELLED).set("cancelAtPeriodEnd", false)
				.set("updatedAt", this.clock.instant()), Subscription.class))
			.then();
	}

	private Mono<Void> userBackToFree(Subscription sub, boolean notify) {
		return applyUserPlan(sub.ownerId())
			.doOnSuccess(change -> {
				if (notify && change != null && change.endedOnFree()) {
					email(BillingEmailEvent.Kind.BACK_TO_FREE, sub.id(), null, change.before());
				}
			})
			.then();
	}

	/** A Personal user's plan before and after {@link #applyUserPlan}. */
	record PlanChange(String before, String after) {

		boolean endedOnFree() {
			return !this.after.equals(this.before)
					&& (this.after.endsWith("free") || this.after.equals("free"));
		}

	}

	/**
	 * One paid source per user: the highest plan of an ACTIVE or PENDING Razorpay subscription (also of an
	 * upgrade cancelled before its first renewal, for the days it was paid for) and
	 * an ACTIVE or BILLING_ISSUE RevenueCat one, else free, set as the user's {@code planCode}
	 * (licenses and limits read it). Empty for a missing, deleted or Business user.
	 */
	Mono<PlanChange> applyUserPlan(String userId) {
		Query paying = Query.query(Criteria.where("ownerType").is(OwnerType.USER).and("ownerId").is(userId)
			.orOperator(Criteria.where("source").is(Subscription.Source.RAZORPAY).and("status").in(SUBSCRIBED),
					Criteria.where("source").is(Subscription.Source.RAZORPAY).and("status").is(Status.CANCELLED)
						.and("replacesSubscriptionId").ne(null).and("planEndedAt").isNull().and("currentPeriodEnd").gt(this.clock.instant()),
					Criteria.where("source").is(Subscription.Source.REVENUECAT).and("status").in(STORE_PAYING),
					Criteria.where("source").is(Subscription.Source.COMPLIMENTARY).and("status").is(Status.ACTIVE)));
		Query personal = Query.query(Criteria.where("_id").is(userId).and("status").ne(User.Status.DELETED)
			.and("edition").ne(User.Edition.BUSINESS));
		String freeCode = this.catalog.freePlanCode(User.Edition.PERSONAL);
		return this.mongo.find(paying, Subscription.class)
			.map(Subscription::planCode)
			.reduce(freeCode, (best, code) -> (this.catalog.tier(code) > this.catalog.tier(best)) ? code : best)
			.flatMap(plan -> this.mongo.findAndModify(personal, new Update().set("planCode", plan),
					FindAndModifyOptions.options().returnNew(false), User.class)
				.map(before -> new PlanChange(before.planCode(), plan)));
	}

	private Mono<Void> setStatus(Subscription sub, Status status) {
		return this.mongo.updateFirst(byId(sub.id()), new Update().set("status", status).set("updatedAt", this.clock.instant()),
				Subscription.class).then();
	}

	private Mono<Business> liveBusiness(String businessId) {
		return this.mongo.findById(businessId, Business.class).filter(b -> b.status() != Business.Status.DELETED);
	}

	/** A Business back to ACTIVE after GRACE or RESTRICTED; any other status unchanged (a suspension stays). */
	private static Business paymentRecovered(Business b) {
		return (b.status() == Business.Status.GRACE || b.status() == Business.Status.RESTRICTED) ? b.withStatus(Business.Status.ACTIVE) : b;
	}

	private void email(BillingEmailEvent.Kind kind, String subscriptionId, String paymentId, String previousPlanCode) {
		this.events.publishEvent(new BillingEmailEvent(kind, subscriptionId, paymentId, previousPlanCode, null, false));
	}

	/** Payment failed; {@code nextChargeAt} is Razorpay's next attempt ({@code charge_at}), null when not sent. */
	private void paymentFailed(Subscription sub, Instant nextChargeAt, boolean halted) {
		this.events.publishEvent(new BillingEmailEvent(BillingEmailEvent.Kind.PAYMENT_FAILED, sub.id(), null, null, nextChargeAt,
				halted));
	}

	private String planName(String planCode) {
		return this.catalog.plan(planCode).map(Plan::name).orElse(Plan.displayName(planCode));
	}

	private static Query byId(String id) {
		return Query.query(Criteria.where("_id").is(id));
	}

	/** Razorpay subscriptions only: cancel, change, seats and deletion never touch a RevenueCat one. */
	private static Query razorpayOf(Owner owner) {
		return ofOwner(owner).addCriteria(Criteria.where("source").is(Subscription.Source.RAZORPAY));
	}

	private static Query ofOwner(Owner owner) {
		return Query.query(Criteria.where("ownerType").is(owner.type()).and("ownerId").is(owner.id()));
	}

	/** Razorpay's Unix seconds, or null when missing or 0. */
	/** How a complimentary subscription renews or expires. */
	public enum ComplimentaryMode {
		FIXED, RECURRING, LIFETIME
	}

	public static final Duration LIFETIME_LICENSE_VALID_FOR = Duration.ofDays(365);

	public static String complimentaryExternalId(OwnerType ownerType, String ownerId) {
		return ((ownerType == OwnerType.BUSINESS) ? "comp:business:" : "comp:user:") + ownerId;
	}

	public Mono<Subscription> findComplimentary(OwnerType ownerType, String ownerId) {
		Query active = Query.query(Criteria.where("externalId").is(complimentaryExternalId(ownerType, ownerId))
			.and("status").is(Status.ACTIVE));
		return this.mongo.findOne(active, Subscription.class);
	}

	public Mono<Subscription> grantComplimentary(OwnerType ownerType, String ownerId, String planCode, ComplimentaryMode mode,
			Instant expiresAt, BillingPeriod period, int seats) {
		Instant now = this.clock.instant();
		BillingPeriod effectivePeriod = (mode == ComplimentaryMode.RECURRING)
				? ((period != null) ? period : BillingPeriod.MONTHLY)
				: null;
		boolean lifetime = mode == ComplimentaryMode.LIFETIME;
		boolean cancelAtPeriodEnd = mode == ComplimentaryMode.FIXED;
		Instant periodEnd = switch (mode) {
			case FIXED -> expiresAt;
			case RECURRING -> now.plus(periodDuration(effectivePeriod));
			case LIFETIME -> null;
		};
		String externalId = complimentaryExternalId(ownerType, ownerId);
		Query byExternal = Query.query(Criteria.where("externalId").is(externalId));
		Update update = new Update()
			.set("ownerType", ownerType)
			.set("ownerId", ownerId)
			.set("source", Subscription.Source.COMPLIMENTARY)
			.set("planCode", planCode)
			.set("period", effectivePeriod)
			.set("seats", seats)
			.set("status", Status.ACTIVE)
			.set("currentPeriodEnd", periodEnd)
			.set("cancelAtPeriodEnd", cancelAtPeriodEnd)
			.set("lifetime", lifetime)
			.set("updatedAt", now)
			.unset("planEndedAt")
			.setOnInsert("_id", Ids.newId())
			.setOnInsert("createdAt", now);
		return this.mongo.findAndModify(byExternal, update, FindAndModifyOptions.options().upsert(true).returnNew(true),
				Subscription.class)
			.flatMap(saved -> applyOwnerPlan(ownerType, ownerId, planCode, seats)
				.then(Mono.fromRunnable(() -> this.events.publishEvent(
					new BillingEmailEvent(BillingEmailEvent.Kind.COMPLIMENTARY_GRANTED, saved.id(), null, null, null, false))))
				.thenReturn(saved));
	}

	public Mono<Void> revokeComplimentary(OwnerType ownerType, String ownerId) {
		Instant now = this.clock.instant();
		Query active = Query.query(Criteria.where("externalId").is(complimentaryExternalId(ownerType, ownerId))
			.and("status").is(Status.ACTIVE));
		Update update = new Update()
			.set("status", Status.EXPIRED)
			.set("cancelAtPeriodEnd", true)
			.set("planEndedAt", now)
			.set("updatedAt", now);
		return this.mongo.findAndModify(active, update, FindAndModifyOptions.options().returnNew(false), Subscription.class)
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.NO_SUBSCRIPTION)))
			.flatMap(_ -> recalculateOwnerPlan(ownerType, ownerId));
	}

	/** Hourly: ends FIXED complimentary subscriptions whose {@code currentPeriodEnd} passed. */
	public Mono<Void> expireComplimentarySubscriptions() {
		Instant now = this.clock.instant();
		Query expired = Query.query(Criteria.where("source").is(Subscription.Source.COMPLIMENTARY)
			.and("status").is(Status.ACTIVE)
			.and("cancelAtPeriodEnd").is(true)
			.and("currentPeriodEnd").lt(now));
		return this.mongo.find(expired, Subscription.class)
			.concatMap(sub -> {
				Query match = Query.query(Criteria.where("_id").is(sub.id()).and("status").is(Status.ACTIVE));
				Update update = new Update().set("status", Status.EXPIRED).set("planEndedAt", now).set("updatedAt", now);
				return this.mongo.findAndModify(match, update, Subscription.class)
					.flatMap(_ -> recalculateOwnerPlan(sub.ownerType(), sub.ownerId()))
					.onErrorResume(error -> {
						log.warn("Could not expire complimentary subscription {}: {}", sub.id(), error.toString());
						return Mono.empty();
					});
			})
			.then();
	}

	/** Hourly: extends RECURRING complimentary subscriptions whose {@code currentPeriodEnd} passed. */
	public Mono<Void> renewRecurringComplimentarySubscriptions() {
		Instant now = this.clock.instant();
		Query due = Query.query(Criteria.where("source").is(Subscription.Source.COMPLIMENTARY)
			.and("status").is(Status.ACTIVE)
			.and("cancelAtPeriodEnd").is(false)
			.and("lifetime").is(false)
			.and("currentPeriodEnd").lt(now));
		return this.mongo.find(due, Subscription.class)
			.concatMap(sub -> {
				Duration step = periodDuration(sub.period());
				Instant nextEnd = sub.currentPeriodEnd().plus(step);
				while (!nextEnd.isAfter(now)) {
					nextEnd = nextEnd.plus(step);
				}
				Query match = Query.query(Criteria.where("_id").is(sub.id()).and("status").is(Status.ACTIVE));
				Update update = new Update().set("currentPeriodEnd", nextEnd).set("updatedAt", now);
				return this.mongo.updateFirst(match, update, Subscription.class)
					.onErrorResume(error -> {
						log.warn("Could not renew complimentary subscription {}: {}", sub.id(), error.toString());
						return Mono.empty();
					});
			})
			.then();
	}

	private Mono<Void> applyOwnerPlan(OwnerType ownerType, String ownerId, String planCode, int seats) {
		if (ownerType == OwnerType.USER) {
			return applyUserPlan(ownerId).then();
		}
		return liveBusiness(ownerId)
			.flatMap(b -> this.business.applyPlan(b, planCode, seats))
			.then();
	}

	private Mono<Void> recalculateOwnerPlan(OwnerType ownerType, String ownerId) {
		if (ownerType == OwnerType.USER) {
			return applyUserPlan(ownerId).then();
		}
		return liveBusiness(ownerId)
			.flatMap(b -> payingBusiness(ownerId)
				.flatMap(paid -> this.business.applyPlan(b, paid.planCode(), paid.seats()))
				.switchIfEmpty(Mono.defer(() -> this.business.applyPlan(b,
						this.catalog.freePlanCode(User.Edition.BUSINESS), b.seats()))))
			.then();
	}

	/**
	 * The subscription that gives a Business its plan: the highest of an ACTIVE or PENDING Razorpay
	 * one (or its approved replacement, from then on) and an ACTIVE complimentary one, and the one
	 * with more seats when both give the same tier; empty when there is none.
	 */
	private Mono<Subscription> payingBusiness(String businessId) {
		Query paying = ofOwner(new Owner(OwnerType.BUSINESS, businessId)).addCriteria(new Criteria().orOperator(
				Criteria.where("source").is(Subscription.Source.RAZORPAY).and("status").in(SUBSCRIBED)
					.and("replacedBySubscriptionId").isNull(),
				// A replacement cancelled before its end: what it replaced no longer counts, so it keeps the plan until then.
				Criteria.where("source").is(Subscription.Source.RAZORPAY).and("status").is(Status.CANCELLED)
					.and("replacesSubscriptionId").ne(null).and("replacedBySubscriptionId").isNull().and("planEndedAt").isNull()
					.and("currentPeriodEnd").gt(this.clock.instant()),
				Criteria.where("source").is(Subscription.Source.COMPLIMENTARY).and("status").is(Status.ACTIVE)))
			.with(Sort.by(Sort.Direction.DESC, "currentPeriodEnd"));
		return this.mongo.find(paying, Subscription.class)
			.reduce((best, sub) -> {
				int higher = Integer.compare(this.catalog.tier(sub.planCode()), this.catalog.tier(best.planCode()));
				return (higher > 0 || (higher == 0 && sub.seats() > best.seats())) ? sub : best;
			});
	}

	/** Gives a Business the best plan it still holds (a PENDING one keeps it in GRACE); empty when there is none. */
	private Mono<Business> applyHeldPlan(Business b) {
		return payingBusiness(b.id())
			.flatMap(paying -> this.business.applyPlan((paying.status() == Status.PENDING) ? b : paymentRecovered(b),
					paying.planCode(), paying.seats()));
	}

	private static Duration periodDuration(BillingPeriod period) {
		return Duration.ofDays((period == BillingPeriod.YEARLY) ? 365 : 30);
	}

	/**
	 * Active subscription period end for {@code user}'s current plan (Personal or Business), or
	 * empty when on Free or when no live subscription has a future {@code currentPeriodEnd}. A
	 * lifetime one ends {@link #LIFETIME_LICENSE_VALID_FOR} after {@code now}, the caller's issue time.
	 */
	public Mono<Instant> activePeriodEnd(User user, Instant now) {
		Owner owner;
		if (user.edition() == User.Edition.BUSINESS) {
			if (user.businessId() == null) {
				return Mono.empty();
			}
			owner = new Owner(OwnerType.BUSINESS, user.businessId());
		}
		else {
			owner = new Owner(OwnerType.USER, user.id());
		}
		Query active = ofOwner(owner)
			.addCriteria(Criteria.where("planCode").is(user.planCode())
				.and("planEndedAt").isNull()
				.and("status").nin(Status.CREATED, Status.HALTED, Status.EXPIRED)
				.orOperator(Criteria.where("lifetime").is(true), Criteria.where("currentPeriodEnd").gt(now)))
			.with(Sort.by(Sort.Direction.DESC, "lifetime", "currentPeriodEnd"))
			.limit(1);
		return this.mongo.findOne(active, Subscription.class)
			.mapNotNull(sub -> sub.lifetime() ? now.plus(LIFETIME_LICENSE_VALID_FOR) : sub.currentPeriodEnd());
	}

	static Instant epoch(JsonNode seconds) {
		long value = seconds.asLong(0);
		return (value > 0) ? Instant.ofEpochSecond(value) : null;
	}

	/** RevenueCat's milliseconds since the epoch, or null when missing. */
	private static Instant epochMillis(JsonNode millis) {
		long value = millis.asLong(0);
		return (value > 0) ? Instant.ofEpochMilli(value) : null;
	}

	private static String nullIfBlank(String value) {
		return value.isBlank() ? null : value;
	}

	/** Whether {@code planCode} is a paid plan of {@code edition} in the plan catalog. */
	private boolean paidPlanOf(String planCode, User.Edition edition) {
		return this.catalog.plan(planCode).filter(plan -> plan.paid() && plan.edition() == edition).isPresent();
	}

	private static ApiException badField(String field, String message) {
		return new ApiException(ErrorCode.BAD_REQUEST, "Invalid request content.")
			.with("errors", List.of(Map.of("field", field, "message", message)));
	}

}
