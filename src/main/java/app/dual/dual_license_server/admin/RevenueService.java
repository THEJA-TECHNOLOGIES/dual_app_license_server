package app.dual.dual_license_server.admin;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;

import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.billing.BillingEvent;
import app.dual.dual_license_server.billing.BillingPeriod;
import app.dual.dual_license_server.billing.Payment;
import app.dual.dual_license_server.billing.PlanPrice;
import app.dual.dual_license_server.billing.Refund;
import app.dual.dual_license_server.billing.Subscription;
import app.dual.dual_license_server.business.Business;
import app.dual.dual_license_server.user.UserActivityDay;

/**
 * Revenue figures of the dashboard and analytics, in paise, INR only. MRR counts Razorpay
 * subscriptions; stores don't tell their prices and complimentary plans are free, so both add
 * nothing but still count as paying owners.
 */
@Service
@RequiredArgsConstructor
class RevenueService {

	private static final String INR = "INR";

	private final ReactiveMongoTemplate mongo;

	private final Clock clock;

	/** MRR now: price x seats of every ACTIVE Razorpay subscription, yearly ones / 12. Null filters match all. */
	Mono<Long> mrr(Subscription.OwnerType ownerType, String plan) {
		return mrrOf(subscriptions(ownerType, plan).and("source").is(Subscription.Source.RAZORPAY)
			.and("status").is(Subscription.Status.ACTIVE));
	}

	/** Businesses whose payment failed: GRACE or RESTRICTED. */
	Mono<Long> overdue() {
		return this.mongo.count(Query.query(Criteria.where("status").in(Business.Status.GRACE, Business.Status.RESTRICTED)),
				Business.class);
	}

	/** Renewal charges Razorpay reported as failing ({@code subscription.pending}: one per billing cycle). */
	Mono<Long> failedRenewals(Instant from, Instant to) {
		return this.mongo.count(Query.query(Criteria.where("source").is(Subscription.Source.RAZORPAY).and("type").is("subscription.pending")
			.and("receivedAt").gte(from).lt(to)), BillingEvent.class);
	}

	/** The last {@code days} IST days, today included. */
	Mono<Long> failedRenewals(int days) {
		Instant now = this.clock.instant();
		LocalDate first = day(now).minusDays(days - 1);
		return failedRenewals(first.atStartOfDay(UserActivityDay.ACTIVITY_ZONE).toInstant(), now.plusSeconds(1));
	}

	/** The {@code revenue} tab for owners of {@code ownerType} and subscriptions of {@code q.plan()} (null = all). */
	Mono<Void> revenue(AdminAnalyticsService.Q q, Subscription.OwnerType ownerType, Map<String, Object> metrics,
			Map<String, List<Map<String, Object>>> series) {
		// A yearly payment counts towards MRR for a year, and tells whether a later one is a renewal.
		Criteria charged = Criteria.where("status").is("captured").and("currency").is(INR)
			.and("paidAt").gte(q.start().atZone(UserActivityDay.ACTIVITY_ZONE).minusDays(366).toInstant()).lt(q.end());
		if (ownerType != null) {
			charged = charged.and("ownerType").is(ownerType);
		}
		Mono<List<Payment>> payments = this.mongo.find(Query.query(charged).with(Sort.by("paidAt")), Payment.class).collectList();
		Mono<List<Subscription>> subs = this.mongo.find(Query.query(subscriptions(ownerType, q.plan())
			.and("status").ne(Subscription.Status.CREATED)), Subscription.class)
			// A replacement nobody approved never was a subscription.
			.filter(sub -> sub.source() != Subscription.Source.RAZORPAY || sub.status() != Subscription.Status.EXPIRED)
			.collectList();
		return payments.zipWhen(_ -> subs)
			.flatMap(found -> {
				Map<String, Subscription> byId = found.getT2().stream().collect(Collectors.toMap(Subscription::id, Function.identity()));
				List<Payment> charges = found.getT1().stream()
					.filter(p -> byId.containsKey(p.subscriptionId()) || (q.plan() == null))
					.toList();
				charges(q, charges, byId, metrics, series);
				owners(q, found.getT2(), series);
				return refunds(q, ownerType, byId.keySet(), series).doOnNext(total -> metrics.put("refunds", total));
			})
			.then(mrr(ownerType, q.plan()).doOnNext(mrr -> metrics.put("mrr", mrr)))
			.then(mrrOf(subscriptions(ownerType, q.plan()).and("source").is(Subscription.Source.RAZORPAY)
				.and("replacedBySubscriptionId").isNull()
				.and("planEndedAt").gte(q.start()).lt(q.end())).doOnNext(mrr -> metrics.put("churnedMrr", mrr)))
			.then(failedRenewals(q.start(), q.end()).doOnNext(count -> metrics.put("failedRenewals", count)))
			.then();
	}

	private static void charges(AdminAnalyticsService.Q q, List<Payment> charges, Map<String, Subscription> byId,
			Map<String, Object> metrics, Map<String, List<Map<String, Object>>> series) {
		Map<LocalDate, Long> perDay = new TreeMap<>();
		Set<String> payers = new HashSet<>();
		Set<String> seen = new HashSet<>();
		long revenue = 0;
		long renewals = 0;
		for (Payment p : charges) {
			boolean topUp = p.kind() == Payment.Kind.SEAT_TOPUP;
			Subscription sub = byId.get(p.subscriptionId());
			boolean replacement = sub != null && sub.replacesSubscriptionId() != null;
			boolean first = topUp || (seen.add(p.subscriptionId()) && !replacement);
			if (p.paidAt().isBefore(q.start())) {
				continue;
			}
			revenue += p.amount();
			renewals += first ? 0 : 1;
			payers.add(p.ownerId());
			perDay.merge(day(p.paidAt()), p.amount(), Long::sum);
		}
		metrics.put("revenue", revenue);
		metrics.put("arpu", payers.isEmpty() ? null : Math.round((double) revenue / payers.size()));
		metrics.put("renewals", renewals);
		series.put("mrr", rows(q, period -> {
			LocalDate end = q.periodEnd(period);
			return charges.stream().filter(p -> p.kind() != Payment.Kind.SEAT_TOPUP).mapToLong(p -> monthly(p, byId.get(p.subscriptionId()), end)).sum();
		}));
		series.put("revenue", sums(q, perDay));
	}

	/** What {@code payment} adds to the MRR of {@code day}: nothing outside the month or year it paid for. */
	private static long monthly(Payment payment, Subscription sub, LocalDate day) {
		boolean yearly = sub != null && sub.period() == BillingPeriod.YEARLY;
		LocalDate paid = day(payment.paidAt());
		LocalDate until = yearly ? paid.plusYears(1) : paid.plusMonths(1);
		if (day.isBefore(paid) || !day.isBefore(until)) {
			return 0;
		}
		return yearly ? payment.amount() / 12 : payment.amount();
	}

	/** New: an owner's first subscription of any source. Churned: their last plan ended and they hold none. */
	private static void owners(AdminAnalyticsService.Q q, List<Subscription> subs, Map<String, List<Map<String, Object>>> series) {
		Map<LocalDate, Long> added = new TreeMap<>();
		Map<LocalDate, Long> churned = new TreeMap<>();
		subs.stream().collect(Collectors.groupingBy(sub -> sub.ownerType() + ":" + sub.ownerId())).values().forEach(own -> {
			own.stream().map(Subscription::createdAt).filter(Objects::nonNull).min(Instant::compareTo)
				.ifPresent(at -> added.merge(day(at), 1L, Long::sum));
			if (own.stream().allMatch(sub -> sub.planEndedAt() != null)) {
				own.stream().map(Subscription::planEndedAt).max(Instant::compareTo)
					.ifPresent(at -> churned.merge(day(at), 1L, Long::sum));
			}
		});
		series.put("newPaidOwners", sums(q, added));
		series.put("churnedPaidOwners", sums(q, churned));
	}

	private Mono<Long> refunds(AdminAnalyticsService.Q q, Subscription.OwnerType ownerType, Collection<String> subscriptionIds,
			Map<String, List<Map<String, Object>>> series) {
		Query processed = Query.query(Criteria.where("status").is(Refund.Status.PROCESSED).and("currency").is(INR)
			.and("processedAt").gte(q.start()).lt(q.end()));
		return this.mongo.find(processed, Refund.class).collectList()
			.zipWhen(found -> this.mongo.find(Query.query(Criteria.where("_id").in(found.stream().map(Refund::paymentId).toList())),
					Payment.class).collectMap(Payment::id))
			.map(found -> {
				Map<LocalDate, Long> perDay = new TreeMap<>();
				long total = 0;
				for (Refund refund : found.getT1()) {
					Payment payment = found.getT2().get(refund.paymentId());
					if (payment == null || (ownerType != null && payment.ownerType() != ownerType)
							|| (q.plan() != null && !subscriptionIds.contains(payment.subscriptionId()))) {
						continue;
					}
					total += refund.amount();
					perDay.merge(day(refund.processedAt()), refund.amount(), Long::sum);
				}
				series.put("refunds", sums(q, perDay));
				return total;
			});
	}

	private Mono<Long> mrrOf(Criteria subscriptions) {
		return this.mongo.find(Query.query(Criteria.where("currency").is(INR)), PlanPrice.class).collectMap(PlanPrice::razorpayPlanId)
			.flatMap(prices -> this.mongo.find(Query.query(subscriptions), Subscription.class)
				.map(sub -> {
					PlanPrice price = prices.get(sub.razorpayPlanId());
					if (price == null) {
						return 0L;
					}
					long charge = price.amount() * Math.max(sub.seats(), 1);
					return (price.period() == BillingPeriod.YEARLY) ? charge / 12 : charge;
				})
				.reduce(0L, Long::sum));
	}

	private static Criteria subscriptions(Subscription.OwnerType ownerType, String plan) {
		Criteria criteria = new Criteria();
		if (ownerType != null) {
			criteria = criteria.and("ownerType").is(ownerType);
		}
		return (plan == null) ? criteria : criteria.and("planCode").is(plan);
	}

	private static List<Map<String, Object>> sums(AdminAnalyticsService.Q q, Map<LocalDate, Long> days) {
		Map<String, Long> totals = new LinkedHashMap<>();
		days.forEach((day, value) -> {
			if (!day.isBefore(q.from()) && !day.isAfter(q.to())) {
				totals.merge(q.groupBy().period(day), value, Long::sum);
			}
		});
		return rows(q, period -> totals.getOrDefault(period, 0L));
	}

	/** {@code [{period, value}]}, every period present. */
	private static List<Map<String, Object>> rows(AdminAnalyticsService.Q q, Function<String, Long> value) {
		List<Map<String, Object>> rows = new ArrayList<>();
		for (String period : q.periods()) {
			Map<String, Object> row = new LinkedHashMap<>();
			row.put("period", period);
			row.put("value", value.apply(period));
			rows.add(row);
		}
		return rows;
	}

	private static LocalDate day(Instant at) {
		return LocalDate.ofInstant(at, UserActivityDay.ACTIVITY_ZONE);
	}

}
