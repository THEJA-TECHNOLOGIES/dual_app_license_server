package app.dual.dual_license_server.billing;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Deletes every billing document of test accounts (Theja Admin's test-account reset only). */
@Slf4j
@Service
@RequiredArgsConstructor
public class BillingReset {

	/** Ids per payload search, so the pattern stays well under MongoDB's length limit. */
	private static final int IDS_PER_SEARCH = 200;

	private final ReactiveMongoTemplate mongo;

	private final RazorpayClient razorpay;

	/**
	 * Cancels the owners' Razorpay subscriptions at once (a failed cancel is logged and counted, never
	 * stops the reset), then deletes their events, refunds, payments and subscriptions, in that order
	 * so a second run still finds what is left. Adds to {@code counts}.
	 */
	public Mono<Void> delete(Subscription.OwnerType ownerType, Collection<String> ownerIds, Map<String, Long> counts) {
		if (ownerIds.isEmpty()) {
			return Mono.empty();
		}
		Query own = Query.query(Criteria.where("ownerType").is(ownerType).and("ownerId").in(ownerIds));
		return Mono.zip(this.mongo.find(own, Subscription.class).collectList(), this.mongo.find(own, Payment.class).collectList())
			.flatMap(found -> {
				List<Subscription> subscriptions = found.getT1();
				List<Payment> payments = found.getT2();
				Query refunds = Query.query(Criteria.where("paymentId").in(payments.stream().map(Payment::id).toList()));
				List<String> named = Stream.of(ownerIds.stream(), subscriptions.stream().map(Subscription::externalId),
						payments.stream().map(Payment::razorpayPaymentId))
					.flatMap(ids -> ids)
					.toList();
				return Flux.fromIterable(subscriptions)
					.filter(BillingReset::mayStillCharge)
					.concatMap(this::cancel)
					.doOnNext(done -> counts.merge(done ? "subscriptionsCancelled" : "subscriptionCancelsFailed", 1L, Long::sum))
					.thenMany(Flux.fromIterable(named).buffer(IDS_PER_SEARCH))
					.concatMap(ids -> remove("billingEvents", naming(ids), BillingEvent.class, counts))
					.then(remove("refunds", refunds, Refund.class, counts))
					.then(this.mongo.remove(Query.query(Criteria.where("_id").in(ownerIds)), AutoRefund.class))
					.then(remove("payments", own, Payment.class, counts))
					.then(remove("subscriptions", own, Subscription.class, counts));
			});
	}

	/** An unpaid CREATED one was never approved, so there is nothing to cancel; one whose cancel failed before is tried again. */
	private static boolean mayStillCharge(Subscription sub) {
		return sub.source() == Subscription.Source.RAZORPAY && (sub.cancelRetryAt() != null
				|| (SubscriptionService.LIVE.contains(sub.status()) && sub.status() != Subscription.Status.CREATED));
	}

	private Mono<Boolean> cancel(Subscription sub) {
		return this.razorpay.cancelSubscription(sub.externalId(), false).thenReturn(true).onErrorResume(error -> {
			log.warn("Could not cancel subscription {} of a test account: {}", sub.externalId(), error.getClass().getSimpleName());
			return Mono.just(false);
		});
	}

	/** Events with one of the ids as a whole JSON string. A store transfer also names another user, so those stay. */
	private static Query naming(List<String> ids) {
		String any = ids.stream().map(Pattern::quote).collect(Collectors.joining("|", "\"(", ")\""));
		return Query.query(Criteria.where("payload").regex(any).and("type").ne("TRANSFER"));
	}

	private Mono<Void> remove(String name, Query query, Class<?> type, Map<String, Long> counts) {
		return this.mongo.remove(query, type).doOnNext(result -> counts.merge(name, result.getDeletedCount(), Long::sum)).then();
	}

}
