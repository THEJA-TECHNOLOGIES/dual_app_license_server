package app.dual.dual_license_server.billing;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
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

import app.dual.dual_license_server.common.exception.ApiException;
import app.dual.dual_license_server.common.exception.ErrorCode;
import app.dual.dual_license_server.user.User;

/**
 * The refund a Personal user gets without staff, when they cancel within 7 days of their first
 * Razorpay payment ever, once per user ({@link AutoRefund}): what they paid for the plan they have. After
 * an upgrade that is only the upgrade's own payment, and the plan before it stays until its paid
 * period ends; otherwise the plan ends at once.
 */
@Service
@RequiredArgsConstructor
public class AutoRefundService {

	static final Duration WINDOW = Duration.ofDays(7);

	/** How long a failed attempt may be finished, also past the 7 days. */
	private static final Duration RETRY = Duration.ofDays(1);

	/** How long one attempt keeps others out; longer than Razorpay can take to answer. */
	private static final Duration LOCK = Duration.ofMinutes(2);

	private static final String REASON = "Cancelled by the user within 7 days (automatic refund)";

	private final ReactiveMongoTemplate mongo;

	private final RefundService refunds;

	private final SubscriptionService subscriptions;

	private final Clock clock;

	/**
	 * The user's captured Razorpay payments (oldest first), those of the plan they have now
	 * ({@code current}), what was refunded of each (by payment id), and their automatic refund, null
	 * before the first.
	 */
	record Standing(List<Payment> payments, List<Payment> current, Map<String, Long> refunded, AutoRefund used) {

		long left(Payment payment) {
			return payment.amount() - this.refunded.getOrDefault(payment.id(), 0L);
		}

		/** What cancelling gives back, in minor units. */
		long total() {
			return this.current.stream().mapToLong(this::left).sum();
		}

		boolean isUsed() {
			return this.used != null && this.used.completedAt() != null;
		}

		/** Within the 7 days, or to finish an attempt that stopped part-way (also when Razorpay had already paid everything). */
		boolean available(Instant now) {
			if (isUsed() || this.current.isEmpty()) {
				return false;
			}
			boolean unfinished = this.used != null && !now.isAfter(this.used.requestedAt().plus(RETRY));
			return unfinished || (total() > 0 && !now.isAfter(this.payments.getFirst().paidAt().plus(WINDOW)));
		}

	}

	/** {@code sub} gives the user's current plan; null on Free. */
	Mono<Standing> standing(String userId, Subscription sub) {
		Query paid = Query.query(Criteria.where("ownerType").is(Subscription.OwnerType.USER).and("ownerId").is(userId)
			.and("status").is("captured").and("razorpayPaymentId").ne(null)).with(Sort.by("paidAt", "_id"));
		return this.mongo.find(paid, Payment.class).collectList()
			.flatMap(payments -> Mono.zip(this.refunds.refunded(payments.stream().map(Payment::id).toList()),
					this.mongo.findById(userId, AutoRefund.class).map(Optional::of).defaultIfEmpty(Optional.empty()))
				.map(found -> new Standing(payments,
						payments.stream().filter(payment -> sub != null && sub.id().equals(payment.subscriptionId())).toList(), found.getT1(), found.getT2().orElse(null))));
	}

	/** The refunds the user's automatic refund made; empty before it. */
	Mono<List<Refund>> made(AutoRefund used) {
		return (used == null || used.refundIds() == null) ? Mono.just(List.of())
				: this.mongo.find(Query.query(Criteria.where("_id").in(used.refundIds())).with(Sort.by("createdAt")), Refund.class).collectList();
	}

	/**
	 * Refunds what was paid for {@code sub}, the user's current plan, and ends that plan; 409 when it was used before or the 7 days are over.
	 * After a failure part-way the same call refunds only what is left, within a day.
	 */
	Mono<Void> refund(User user, Subscription sub) {
		return standing(user.id(), sub).flatMap(before -> {
			if (before.isUsed()) {
				return Mono.error(new ApiException(ErrorCode.REFUND_ALREADY_USED));
			}
			if (!before.available(this.clock.instant())) {
				return Mono.error(new ApiException(ErrorCode.REFUND_NOT_AVAILABLE));
			}
			return claim(user, before.current().getFirst())
				// Read again: another request may have refunded meanwhile.
				.then(Mono.defer(() -> standing(user.id(), sub)))
				.flatMap(now -> refundCurrent(now, sub))
				.flatMap(ids -> update(user.id(), new Update().set("completedAt", this.clock.instant()).set("refundIds", ids)))
				.onErrorResume(error -> (error instanceof ApiException refused && refused.getCode() == ErrorCode.REFUND_ALREADY_USED) ? Mono.error(error)
						: update(user.id(), new Update().set("lockedUntil", this.clock.instant())).then(Mono.error(error)));
		});
	}

	/** One insert or one update in the database, so two requests at once can't both refund. */
	private Mono<AutoRefund> claim(User user, Payment refunded) {
		Instant now = this.clock.instant();
		Query free = Query.query(Criteria.where("_id").is(user.id()).and("completedAt").isNull().and("lockedUntil").lte(now));
		Update claim = new Update().set("lockedUntil", now.plus(LOCK)).setOnInsert("planCode", user.planCode())
			.setOnInsert("paidOn", refunded.paidAt()).setOnInsert("requestedAt", now);
		return this.mongo.findAndModify(free, claim, FindAndModifyOptions.options().upsert(true).returnNew(true), AutoRefund.class)
			.onErrorMap(DuplicateKeyException.class, _ -> new ApiException(ErrorCode.REFUND_ALREADY_USED));
	}

	/** Refunding a plan's own charge ends it; an upgrade is ended here. Gives the refund ids. */
	private Mono<List<String>> refundCurrent(Standing now, Subscription sub) {
		return Flux.fromIterable(now.current())
			.concatMap(payment -> (now.left(payment) > 0) ? this.refunds.refund(payment, now.left(payment), null, REASON).then()
					// Refunded by an attempt whose answer never arrived: the plan must still end.
					: this.subscriptions.endRefunded(payment).then())
			.then((sub.status() == Subscription.Status.AUTHENTICATED) ? Mono.defer(() -> this.subscriptions.endUpgrade(sub)) : Mono.<Void>empty())
			.thenMany(Flux.fromIterable(now.current()).concatMap(payment -> this.refunds.of(payment.id())).concatMapIterable(made -> made))
			.filter(refund -> refund.status() != Refund.Status.FAILED)
			.map(Refund::id)
			.collectList();
	}

	private Mono<Void> update(String userId, Update update) {
		return this.mongo.updateFirst(Query.query(Criteria.where("_id").is(userId)), update, AutoRefund.class).then();
	}

}
