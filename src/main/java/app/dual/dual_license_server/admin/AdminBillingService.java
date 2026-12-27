package app.dual.dual_license_server.admin;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.admin.dto.request.RefundPaymentRequest;
import app.dual.dual_license_server.admin.dto.response.AdminBillingEventPageResponse;
import app.dual.dual_license_server.admin.dto.response.AdminBillingEventResponse;
import app.dual.dual_license_server.admin.dto.response.AdminPaymentPageResponse;
import app.dual.dual_license_server.admin.dto.response.AdminPaymentResponse;
import app.dual.dual_license_server.admin.dto.response.AdminRefundResponse;
import app.dual.dual_license_server.admin.dto.response.AdminSubscriptionPageResponse;
import app.dual.dual_license_server.admin.dto.response.BillingOwnerResponse;
import app.dual.dual_license_server.admin.mapper.AdminBillingMapper;
import app.dual.dual_license_server.billing.BillingEvent;
import app.dual.dual_license_server.billing.Payment;
import app.dual.dual_license_server.billing.RefundService;
import app.dual.dual_license_server.billing.RevenueCatWebhookService;
import app.dual.dual_license_server.billing.Subscription;
import app.dual.dual_license_server.billing.WebhookService;
import app.dual.dual_license_server.business.AuditService;
import app.dual.dual_license_server.business.Business;
import app.dual.dual_license_server.common.exception.ApiException;
import app.dual.dual_license_server.common.exception.ErrorCode;
import app.dual.dual_license_server.user.User;

/** Theja Admin money: subscriptions, payments, refunds and webhook events of every owner. */
@Service
@RequiredArgsConstructor
public class AdminBillingService {

	/** The money roles. */
	static final StaffRole[] MONEY = { StaffRole.OWNER, StaffRole.FINANCE };

	private static final String CSV_HEADER = "paidAt,ownerType,ownerId,ownerName,ownerEmail,amount,refunded,currency,status,method,razorpayPaymentId,razorpayInvoiceId,invoiceUrl";

	private final StaffAccess access;

	private final StaffAuditService audit;

	private final RefundService refunds;

	private final WebhookService razorpayWebhooks;

	private final RevenueCatWebhookService revenueCatWebhooks;

	private final ReactiveMongoTemplate mongo;

	private final AdminBillingMapper mapper;

	/** Whether the member may see and change money. */
	static boolean money(Staff member) {
		return member.role() == StaffRole.OWNER || member.role() == StaffRole.FINANCE;
	}

	/** {@code GET /admin/v1/subscriptions}: newest first; unpaid checkouts only with {@code status=CREATED}. */
	public Mono<AdminSubscriptionPageResponse> subscriptions(StaffPrincipal principal, Subscription.Source source,
			Subscription.Status status, Subscription.OwnerType ownerType, String ownerId, int page, int size) {
		List<Criteria> all = owner(ownerType, ownerId);
		all.add((status != null) ? Criteria.where("status").is(status) : Criteria.where("status").ne(Subscription.Status.CREATED));
		if (source != null) {
			all.add(Criteria.where("source").is(source));
		}
		Query query = Query.query(new Criteria().andOperator(all));
		return StaffAccess.validPage(page, size)
			.then(this.access.caller(principal, StaffRole.values()))
			.flatMap(_ -> this.mongo.find(paged(query, "createdAt", page, size), Subscription.class).collectList())
			.zipWhen(found -> owners(found.stream().map(s -> new OwnerKey(s.ownerType(), s.ownerId())).toList()))
			.map(found -> found.getT1().stream()
				.map(s -> this.mapper.toSubscription(s, found.getT2().get(new OwnerKey(s.ownerType(), s.ownerId()))))
				.toList())
			.zipWhen(_ -> this.mongo.count(query, Subscription.class), AdminSubscriptionPageResponse::new);
	}

	/** {@code GET /admin/v1/payments}: newest first; {@code from} inclusive, {@code to} exclusive. */
	public Mono<AdminPaymentPageResponse> payments(StaffPrincipal principal, Subscription.OwnerType ownerType, String ownerId,
			String status, Instant from, Instant to, int page, int size) {
		Query query = payments(ownerType, ownerId, status, from, to);
		return StaffAccess.validPage(page, size)
			.then(this.access.caller(principal, StaffRole.values()))
			.flatMap(_ -> this.mongo.find(paged(query, "paidAt", page, size), Payment.class).collectList())
			.flatMap(this::toPayments)
			.zipWhen(_ -> this.mongo.count(query, Payment.class), AdminPaymentPageResponse::new);
	}

	/** {@code GET /admin/v1/payments.csv}: every matching payment; money roles, audited. */
	public Mono<String> paymentsCsv(StaffPrincipal principal, Subscription.OwnerType ownerType, String ownerId, String status,
			Instant from, Instant to) {
		Query query = payments(ownerType, ownerId, status, from, to).with(newest("paidAt"));
		Map<String, Object> filters = new LinkedHashMap<>();
		filters.put("ownerType", ownerType);
		filters.put("ownerId", ownerId);
		filters.put("status", status);
		filters.put("from", from);
		filters.put("to", to);
		filters.values().removeIf(Objects::isNull);
		filters.replaceAll((_, value) -> value.toString());
		return this.access.caller(principal, MONEY)
			.flatMap(caller -> this.mongo.find(query, Payment.class).collectList()
				.flatMap(this::toPayments)
				.flatMap(rows -> this.audit.record(caller, StaffAuditService.Entry.builder()
					.action("payments.export")
					.targetType("payments")
					.details(filters)
					.build()).thenReturn(csv(rows))));
	}

	/**
	 * {@code POST /admin/v1/payments/{id}/refund}: money roles with step-up; {@code amount} in whole
	 * rupees, or whatever is left. A full refund of the charge that pays for the current period ends
	 * the subscription (see {@link RefundService#refund}).
	 */
	public Mono<AdminRefundResponse> refund(StaffPrincipal principal, String paymentId, RefundPaymentRequest request) {
		String reason = request.reason().trim();
		return this.access.caller(principal, MONEY)
			.flatMap(caller -> payment(paymentId)
				.flatMap(payment -> this.refunds.refundable(payment)
					.flatMap(left -> {
						long amount = (request.amount() == null) ? left
								: request.amount().multiply(BigDecimal.valueOf(100)).longValueExact();
						return (amount > left)
								? Mono.<Long>error(StaffAccess.badField("amount", "is more than what is left of the payment"))
								: Mono.just(amount);
					})
					.flatMap(amount -> this.access.stepUp(caller, request.totpCode())
						.then(Mono.defer(() -> this.refunds.refund(payment, amount, caller.id(), reason))))
					.flatMap(refund -> this.audit.record(caller, StaffAuditService.Entry.builder()
						.action("payment.refund")
						.targetType("payment")
						.targetId(payment.id())
						.targetLabel(payment.razorpayPaymentId())
						.businessId((payment.ownerType() == Subscription.OwnerType.BUSINESS) ? payment.ownerId() : null)
						.reason(reason)
						.details(Map.of("amount", refund.amount(), "currency", refund.currency(), "razorpayRefundId",
								refund.razorpayRefundId(), "planEnded", Boolean.TRUE.equals(refund.planEnded())))
						.build())
						.then(this.refunds.cancelPending(payment))
						.map(pending -> this.mapper.toRefund(refund, pending)))));
	}

	/** {@code GET /admin/v1/payments/{id}/refunds}: every role, newest first. */
	public Mono<List<AdminRefundResponse>> refunds(StaffPrincipal principal, String paymentId) {
		return this.access.caller(principal, StaffRole.values())
			.then(payment(paymentId))
			.flatMap(payment -> this.refunds.of(payment.id())
				.zipWith(this.refunds.cancelPending(payment)))
			.map(found -> found.getT1().stream().map(refund -> this.mapper.toRefund(refund, found.getT2())).toList());
	}

	/** {@code GET /admin/v1/billing-events}: newest first; the raw payload only for the money roles. */
	public Mono<AdminBillingEventPageResponse> events(StaffPrincipal principal, Subscription.Source source, Boolean failed,
			String type, int page, int size) {
		List<Criteria> all = new ArrayList<>();
		if (source != null) {
			all.add(Criteria.where("source").is(source));
		}
		if (failed != null) {
			all.add(failed ? Criteria.where("error").ne(null) : Criteria.where("error").isNull());
		}
		if (StringUtils.hasText(type)) {
			all.add(Criteria.where("type").is(type.trim()));
		}
		Query query = Query.query(all.isEmpty() ? new Criteria() : new Criteria().andOperator(all));
		return StaffAccess.validPage(page, size)
			.then(this.access.caller(principal, StaffRole.values()))
			.flatMap(caller -> this.mongo.find(paged(query, "receivedAt", page, size), BillingEvent.class)
				.map(event -> this.mapper.toEvent(event, money(caller) ? event.payload() : null))
				.collectList())
			.zipWhen(_ -> this.mongo.count(query, BillingEvent.class), AdminBillingEventPageResponse::new);
	}

	/**
	 * {@code POST /admin/v1/billing-events/{id}/retry}: processes it again like the hourly job; money
	 * roles, audited. Only an unprocessed event: replaying an old one could bring back an ended plan.
	 */
	public Mono<AdminBillingEventResponse> retry(StaffPrincipal principal, String id, String reason) {
		return this.access.caller(principal, MONEY)
			.flatMap(caller -> this.mongo.findById(id, BillingEvent.class)
				.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.BILLING_EVENT_NOT_FOUND)))
				.flatMap(event -> {
					if (event.processedAt() != null) {
						return Mono.error(new ApiException(ErrorCode.BILLING_EVENT_PROCESSED));
					}
					Mono<Void> work = (event.source() == Subscription.Source.REVENUECAT) ? this.revenueCatWebhooks.retry(event)
							: this.razorpayWebhooks.retry(event);
					return work.then(this.audit.record(caller, StaffAuditService.Entry.builder()
						.action("billing-event.retry")
						.targetType("billing-event")
						.targetId(event.id())
						.targetLabel(event.type())
						.reason(reason)
						.build()));
				})
				.then(this.mongo.findById(id, BillingEvent.class))
				.map(event -> this.mapper.toEvent(event, event.payload())));
	}

	private Mono<Payment> payment(String id) {
		return this.mongo.findById(id, Payment.class).switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.PAYMENT_NOT_FOUND)));
	}

	private static Query payments(Subscription.OwnerType ownerType, String ownerId, String status, Instant from, Instant to) {
		List<Criteria> all = owner(ownerType, ownerId);
		if (StringUtils.hasText(status)) {
			// Razorpay's own values, stored as sent: captured, failed...
			all.add(Criteria.where("status").is(status.trim().toLowerCase(Locale.ROOT)));
		}
		if (from != null) {
			all.add(Criteria.where("paidAt").gte(from));
		}
		if (to != null) {
			all.add(Criteria.where("paidAt").lt(to));
		}
		return Query.query(all.isEmpty() ? new Criteria() : new Criteria().andOperator(all));
	}

	private static List<Criteria> owner(Subscription.OwnerType ownerType, String ownerId) {
		List<Criteria> all = new ArrayList<>();
		if (ownerType != null) {
			all.add(Criteria.where("ownerType").is(ownerType));
		}
		if (StringUtils.hasText(ownerId)) {
			all.add(Criteria.where("ownerId").is(ownerId.trim()));
		}
		return all;
	}

	private static Query paged(Query query, String dateField, int page, int size) {
		return Query.of(query).with(newest(dateField)).skip((long) page * size).limit(size);
	}

	private static Sort newest(String dateField) {
		return Sort.by(Sort.Direction.DESC, dateField, "_id");
	}

	private Mono<List<AdminPaymentResponse>> toPayments(List<Payment> payments) {
		return owners(payments.stream().map(p -> new OwnerKey(p.ownerType(), p.ownerId())).toList())
			.zipWhen(_ -> this.refunds.refunded(payments.stream().map(Payment::id).toList()))
			.map(found -> payments.stream()
				.map(p -> this.mapper.toPayment(p, found.getT1().get(new OwnerKey(p.ownerType(), p.ownerId())),
						found.getT2().getOrDefault(p.id(), 0L)))
				.toList());
	}

	private record OwnerKey(Subscription.OwnerType type, String id) {
	}

	/** Name and email of each owner; a Business shows its Owner's email. */
	private Mono<Map<OwnerKey, BillingOwnerResponse>> owners(Collection<OwnerKey> keys) {
		Set<String> businessIds = ids(keys, Subscription.OwnerType.BUSINESS);
		return this.mongo.find(Query.query(Criteria.where("_id").in(businessIds)), Business.class).collectList().flatMap(businesses -> {
			Set<String> userIds = ids(keys, Subscription.OwnerType.USER);
			businesses.stream().map(Business::ownerUserId).filter(Objects::nonNull).forEach(userIds::add);
			return this.mongo.find(Query.query(Criteria.where("_id").in(userIds)), User.class).collectMap(User::id).map(users -> {
				Map<OwnerKey, BillingOwnerResponse> owners = new HashMap<>();
				keys.forEach(key -> owners.put(key, new BillingOwnerResponse(key.type(), key.id(), null, null)));
				users.values().forEach(user -> owners.computeIfPresent(new OwnerKey(Subscription.OwnerType.USER, user.id()),
						(key, _) -> new BillingOwnerResponse(key.type(), key.id(), user.displayName(), user.email())));
				businesses.forEach(b -> {
					User owner = (b.ownerUserId() == null) ? null : users.get(b.ownerUserId());
					OwnerKey key = new OwnerKey(Subscription.OwnerType.BUSINESS, b.id());
					owners.put(key, new BillingOwnerResponse(key.type(), key.id(), b.name(), (owner == null) ? null : owner.email()));
				});
				return owners;
			});
		});
	}

	private static Set<String> ids(Collection<OwnerKey> keys, Subscription.OwnerType type) {
		return keys.stream().filter(key -> key.type() == type).map(OwnerKey::id).collect(Collectors.toSet());
	}

	/** Amounts in currency units (rupees), as people read them in a spreadsheet. */
	private static String csv(List<AdminPaymentResponse> payments) {
		StringBuilder out = new StringBuilder(CSV_HEADER).append("\r\n");
		payments.forEach(p -> out.append(AuditService.csvRow(String.valueOf(p.paidAt()), String.valueOf(p.owner().type()), p.owner().id(),
				p.owner().name(), p.owner().email(), units(p.amount()), units(p.refundedAmount()), p.currency(), p.status(), p.method(),
				p.razorpayPaymentId(), p.razorpayInvoiceId(), p.invoiceUrl())));
		return out.toString();
	}

	private static String units(long minor) {
		return BigDecimal.valueOf(minor, 2).toPlainString();
	}

}
