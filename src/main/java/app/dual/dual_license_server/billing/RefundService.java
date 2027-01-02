package app.dual.dual_license_server.billing;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;

import lombok.RequiredArgsConstructor;
import org.bson.Document;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;

import app.dual.dual_license_server.billing.dto.request.RefundRequestRequest;
import app.dual.dual_license_server.billing.event.RefundProcessedEvent;
import app.dual.dual_license_server.billing.event.RefundRequestedEvent;
import app.dual.dual_license_server.business.AuditEvent;
import app.dual.dual_license_server.business.AuditService;
import app.dual.dual_license_server.business.BusinessRole;
import app.dual.dual_license_server.business.BusinessService;
import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.common.exception.ApiException;
import app.dual.dual_license_server.common.exception.ErrorCode;
import app.dual.dual_license_server.common.ratelimit.RateLimiter;
import app.dual.dual_license_server.notification.MailProperties;
import app.dual.dual_license_server.user.User;

/**
 * Refunds of Razorpay payments: a Business's request to Theja support, the refund staff make, and
 * Razorpay's refund webhooks. A full refund by staff of the charge that pays for the current period
 * ends the subscription; any other refund (a seat top-up's too) leaves it as it is.
 */
@Service
@RequiredArgsConstructor
public class RefundService {

	static final int REQUESTS_PER_DAY = 5;

	/** Razorpay's limit for one note. */
	private static final int NOTE_LENGTH = 256;

	private final ReactiveMongoTemplate mongo;

	private final RazorpayClient razorpay;

	private final SubscriptionService subscriptions;

	private final BusinessService business;

	private final AuditService audit;

	private final RateLimiter rateLimiter;

	private final MailProperties mail;

	private final ApplicationEventPublisher events;

	private final Clock clock;

	/**
	 * {@code POST /v1/business/billing/refund-request}: OWNER or BILLING; tells support (503 when no
	 * support email is set) and audits {@code refund.request}. Razorpay is not called.
	 */
	public Mono<Void> request(String userId, RefundRequestRequest request) {
		String reason = request.reason().trim();
		return this.business.businessFor(userId, BusinessRole.OWNER, BusinessRole.BILLING).flatMap(b -> {
			if (!StringUtils.hasText(this.mail.supportEmail())) {
				return Mono.error(new ApiException(ErrorCode.EMAIL_UNAVAILABLE, "Refund requests can't be sent right now."));
			}
			Query own = Query.query(Criteria.where("_id").is(request.paymentId()).and("ownerType").is(Subscription.OwnerType.BUSINESS)
				.and("ownerId").is(b.id()));
			return this.mongo.findOne(own, Payment.class)
				.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.PAYMENT_NOT_FOUND)))
				.flatMap(payment -> this.rateLimiter.check("refund-request:" + b.id(), REQUESTS_PER_DAY, Duration.ofDays(1))
					.then(this.audit.record(AuditService.Entry.builder()
						.businessId(b.id())
						.actorUserId(userId)
						.action("refund.request")
						.targetType("PAYMENT")
						.targetId(payment.id())
						.targetLabel(payment.razorpayPaymentId())
						.reason(reason)
						.build()))
					.then(this.mongo.findById(userId, User.class))
					.doOnNext(user -> this.events.publishEvent(new RefundRequestedEvent(b.id(), b.name(), payment,
							user.displayName() + " (" + user.email() + ")", reason))))
				.then();
		});
	}

	/** What can still be refunded: the captured amount minus refunds that didn't fail; else 409. */
	public Mono<Long> refundable(Payment payment) {
		Mono<Boolean> store = (payment.razorpayPaymentId() == null) ? Mono.just(true)
				: (payment.subscriptionId() == null) ? Mono.just(false)
						: this.mongo.exists(Query.query(Criteria.where("_id").is(payment.subscriptionId())
							.and("source").is(Subscription.Source.REVENUECAT)), Subscription.class);
		return store.flatMap(fromStore -> {
			if (fromStore) {
				return Mono.error(new ApiException(ErrorCode.STORE_REFUND_ONLY));
			}
			if (!"captured".equals(payment.status())) {
				return Mono.error(new ApiException(ErrorCode.PAYMENT_NOT_REFUNDABLE));
			}
			return refunded(List.of(payment.id())).map(totals -> payment.amount() - totals.getOrDefault(payment.id(), 0L));
		})
			.filter(left -> left > 0)
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.PAYMENT_NOT_REFUNDABLE, "This payment is already fully refunded.")));
	}

	/**
	 * Refunds {@code amount} (minor units) at Razorpay, then stores it; a refusal is 502 and nothing
	 * is stored. Once the whole payment is refunded, see {@link SubscriptionService#endRefunded}.
	 * {@code staffId} is null for an automatic refund ({@link AutoRefundService}).
	 */
	public Mono<Refund> refund(Payment payment, long amount, String staffId, String reason) {
		Map<String, String> notes = Map.of("refundBy", (staffId == null) ? "customer" : staffId, "reason",
				reason.substring(0, Math.min(reason.length(), NOTE_LENGTH)));
		return this.razorpay.refundPayment(payment.razorpayPaymentId(), amount, notes)
			// The webhook may already have stored it, so this only adds who and why.
			.flatMap(entity -> save(entity, payment, new Update().set("reason", reason).set("staffId", staffId)
				.setOnInsert("status", Refund.Status.PENDING)))
			.flatMap(refund -> refunded(List.of(payment.id()))
				.filter(totals -> totals.getOrDefault(payment.id(), 0L) >= payment.amount())
				.flatMap(_ -> this.subscriptions.endRefunded(payment))
				.filter(Boolean::booleanValue)
				.flatMap(_ -> this.mongo.findAndModify(Query.query(Criteria.where("_id").is(refund.id())),
						new Update().set("planEnded", true), FindAndModifyOptions.options().returnNew(true), Refund.class))
				.defaultIfEmpty(refund));
	}

	/** Whether Razorpay still has to cancel the payment's subscription (the hourly job retries it). */
	public Mono<Boolean> cancelPending(Payment payment) {
		return this.mongo.exists(Query.query(Criteria.where("_id").is(payment.subscriptionId()).and("cancelRetryAt").ne(null)),
				Subscription.class);
	}

	/** {@code refund.processed} and {@code refund.failed}; other refund events change nothing. */
	Mono<Void> handleEvent(String type, JsonNode event) {
		Refund.Status status = switch (type) {
			case "refund.processed" -> Refund.Status.PROCESSED;
			case "refund.failed" -> Refund.Status.FAILED;
			default -> null;
		};
		if (status == null) {
			return Mono.empty();
		}
		JsonNode entity = event.path("payload").path("refund").path("entity");
		String paymentId = entity.path("payment_id").asString("");
		return this.mongo.findOne(Query.query(Criteria.where("razorpayPaymentId").is(paymentId)), Payment.class)
			.switchIfEmpty(Mono.error(() -> new IllegalStateException("Unknown payment " + paymentId)))
			// Also stores a refund made in the Razorpay dashboard.
			.flatMap(payment -> save(entity, payment, new Update().setOnInsert("status", Refund.Status.PENDING)
				.setOnInsert("reason", entity.path("notes").path("reason").asString("Refunded in Razorpay"))))
			.flatMap(refund -> this.mongo.updateFirst(Query.query(Criteria.where("_id").is(refund.id()).and("processedAt").isNull()),
					new Update().set("status", status).set("processedAt", this.clock.instant()), Refund.class)
				.filter(result -> result.getModifiedCount() > 0)
				.flatMap(_ -> {
					if (status == Refund.Status.FAILED) {
						return auditFailed(refund);
					}
					this.events.publishEvent(new RefundProcessedEvent(refund.id()));
					return Mono.empty();
				}))
			.then();
	}

	/** Theja audit entry for staff to follow up: a plan the refund ended stays ended. */
	private Mono<Void> auditFailed(Refund refund) {
		return this.mongo.findById(refund.paymentId(), Payment.class)
			.flatMap(payment -> this.mongo.insert(AuditEvent.builder()
				.id(Ids.newId())
				.businessId((payment.ownerType() == Subscription.OwnerType.BUSINESS) ? payment.ownerId() : null)
				.actorUserId(refund.staffId())
				.actorName("Razorpay")
				.action("payment.refund-failed")
				.targetType("payment")
				.targetId(payment.id())
				.targetLabel(payment.razorpayPaymentId())
				.details(Map.of("amount", refund.amount(), "currency", refund.currency(), "razorpayRefundId",
						refund.razorpayRefundId(), "planEnded", Boolean.TRUE.equals(refund.planEnded())))
				.createdAt(this.clock.instant())
				.actorType(AuditEvent.ActorType.STAFF)
				.scope(AuditEvent.Scope.THEJA)
				.build()))
			.then();
	}

	/** The refunds of a payment, newest first. */
	public Mono<List<Refund>> of(String paymentId) {
		return this.mongo.find(Query.query(Criteria.where("paymentId").is(paymentId)).with(Sort.by(Sort.Direction.DESC, "createdAt")),
				Refund.class).collectList();
	}

	/** Refunded so far (failed refunds left out) per payment id; payments without refunds are missing. */
	public Mono<Map<String, Long>> refunded(Collection<String> paymentIds) {
		Aggregation totals = Aggregation.newAggregation(
				Aggregation.match(Criteria.where("paymentId").in(paymentIds).and("status").ne(Refund.Status.FAILED.name())),
				Aggregation.group("paymentId").sum("amount").as("total"));
		return this.mongo.aggregate(totals, "refunds", Document.class)
			.collectMap(row -> row.getString("_id"), row -> ((Number) row.get("total")).longValue());
	}

	/** One document per Razorpay refund id, whichever of our call and the webhook comes first. */
	private Mono<Refund> save(JsonNode entity, Payment payment, Update update) {
		Instant now = this.clock.instant();
		return this.mongo.findAndModify(Query.query(Criteria.where("razorpayRefundId").is(entity.path("id").asString())),
				update.setOnInsert("_id", Ids.newId())
					.setOnInsert("paymentId", payment.id())
					.setOnInsert("amount", entity.path("amount").asLong())
					.setOnInsert("currency", payment.currency())
					.setOnInsert("createdAt", now),
				FindAndModifyOptions.options().upsert(true).returnNew(true), Refund.class);
	}

}
