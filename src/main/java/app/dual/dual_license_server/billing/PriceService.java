package app.dual.dual_license_server.billing;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.billing.dto.response.PublicPlanResponse;
import app.dual.dual_license_server.billing.dto.response.PublicPriceResponse;
import app.dual.dual_license_server.billing.mapper.BillingMapper;

/** Which price a plan has for a region and period: the newest active one, else the US one. */
@Slf4j
@Service
@RequiredArgsConstructor
public class PriceService {

	private final ReactiveMongoTemplate mongo;

	private final PlanCatalog catalog;

	private final BillingMapper mapper;

	/** Upper-case two-letter region, else {@code US}. */
	public static String region(String region) {
		return (region != null && region.trim().matches("[A-Za-z]{2}")) ? region.trim().toUpperCase(Locale.ROOT)
				: PlanPrice.FALLBACK_REGION;
	}

	/** The price to charge: the region's newest active price, else the US one; empty when neither exists. */
	public Mono<PlanPrice> current(String planCode, String region, BillingPeriod period) {
		String wanted = region(region);
		return newest(planCode, wanted, period)
			.switchIfEmpty(Mono.defer(() -> wanted.equals(PlanPrice.FALLBACK_REGION) ? Mono.empty()
					: newest(planCode, PlanPrice.FALLBACK_REGION, period)));
	}

	/**
	 * {@code GET /v1/plans}: every active plan by edition, tier and code, each period priced for
	 * the region, else US, else null. An unknown region is US.
	 */
	public Mono<List<PublicPlanResponse>> publicPlans(String region) {
		String wanted = region(region);
		return active().map(prices -> {
			List<PublicPlanResponse> result = this.catalog.all().stream().filter(Plan::active)
				.sorted(Comparator.comparing(Plan::edition).thenComparing(Plan::tier).thenComparing(Plan::code))
				.map(plan -> this.mapper.toPublicPlan(plan, price(prices, plan.code(), wanted, BillingPeriod.MONTHLY),
						price(prices, plan.code(), wanted, BillingPeriod.YEARLY)))
				.toList();
			log.info("Public plans resolved: requestedRegion={}, resolvedRegion={}, count={}", region, wanted,
					result.size());
			return result;
		});
	}

	private PublicPriceResponse price(List<PlanPrice> newestFirst,
			String planCode, String region, BillingPeriod period) {
		PlanPrice found = newestFirst.stream()
			.filter(p -> p.planCode().equals(planCode) && p.period() == period && p.region().equals(region))
			.findFirst()
			.orElseGet(() -> newestFirst.stream()
				.filter(p -> p.planCode().equals(planCode) && p.period() == period && p.region().equals(PlanPrice.FALLBACK_REGION))
				.findFirst()
				.orElse(null));
		return Objects.isNull(found) ? null : this.mapper.toPublicPrice(found);
	}

	/** Every active price, newest first. */
	public Mono<List<PlanPrice>> active() {
		return this.mongo.find(Query.query(Criteria.where("active").is(true)).with(Sort.by(Sort.Direction.DESC, "createdAt")),
				PlanPrice.class).collectList();
	}

	private Mono<PlanPrice> newest(String planCode, String region, BillingPeriod period) {
		Query query = Query.query(Criteria.where("planCode").is(planCode).and("region").is(region).and("period").is(period)
			.and("active").is(true)).with(Sort.by(Sort.Direction.DESC, "createdAt")).limit(1);
		return this.mongo.findOne(query, PlanPrice.class);
	}

}
