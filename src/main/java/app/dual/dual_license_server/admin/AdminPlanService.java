package app.dual.dual_license_server.admin;

import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;

import app.dual.dual_license_server.admin.dto.request.AdminCreatePlanRequest;
import app.dual.dual_license_server.admin.dto.request.AdminLinkPriceRequest;
import app.dual.dual_license_server.admin.dto.request.AdminPlanUpdateRequest;
import app.dual.dual_license_server.admin.dto.request.AdminPriceRequest;
import app.dual.dual_license_server.admin.dto.response.AdminPlanChangeResponse;
import app.dual.dual_license_server.admin.dto.response.AdminPlanResponse;
import app.dual.dual_license_server.admin.dto.response.AdminPriceResponse;
import app.dual.dual_license_server.admin.dto.response.PriceCoverageResponse;
import app.dual.dual_license_server.admin.dto.response.RazorpayPlanResponse;
import app.dual.dual_license_server.admin.mapper.AdminBillingMapper;
import app.dual.dual_license_server.billing.BillingPeriod;
import app.dual.dual_license_server.billing.Plan;
import app.dual.dual_license_server.billing.PlanCatalog;
import app.dual.dual_license_server.billing.PlanPrice;
import app.dual.dual_license_server.billing.RazorpayClient;
import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.common.exception.ApiException;
import app.dual.dual_license_server.common.exception.ErrorCode;

/**
 * Theja Admin plans: every role reads them; staff OWNER edits name, limits and {@code active}
 * with step-up. Lowering a limit deletes nothing; users get new limits at their next license or
 * {@code /v1/me}. Prices ("money": OWNER and FINANCE) are created through the Razorpay Plans API or
 * linked to an existing Razorpay plan, with step-up; deactivating needs only a reason.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminPlanService {

	private static final StaffRole[] MONEY = { StaffRole.OWNER, StaffRole.FINANCE };

	private final StaffAccess access;

	private final StaffAuditService audit;

	private final PlanCatalog catalog;

	private final ReactiveMongoTemplate mongo;

	private final AdminBillingMapper mapper;

	private final RazorpayClient razorpay;

	private final Clock clock;

	/** {@code POST /admin/v1/plans}: OWNER, step-up; audited {@code plan.create}. */
	public Mono<AdminPlanResponse> create(StaffPrincipal principal, AdminCreatePlanRequest request) {
		String code = Plan.codeFor(request.edition(), request.name());
		if (code.endsWith("_")) {
			return Mono.error(StaffAccess.badField("name", "must contain letters or digits"));
		}
		return this.access.caller(principal, StaffRole.OWNER)
			.flatMap(caller -> this.mongo.exists(Query.query(Criteria.where("_id").is(code)), Plan.class)
				.flatMap(exists -> exists
						? Mono.<AdminPlanResponse>error(StaffAccess.badField("name", "plan '" + code + "' already exists"))
						: this.access.stepUp(caller, request.totpCode()).flatMap(actor -> {
							log.info("Creating plan: code={}, edition={}, name={}, paid={}, tier={}", code,
									request.edition(), request.name().trim(), request.paid(), request.tier());
							String entitlement = (request.revenuecatEntitlement() != null
									&& !request.revenuecatEntitlement().isBlank())
											? request.revenuecatEntitlement().trim() : null;
							Plan plan = new Plan(code, request.edition(), request.name().trim(),
									this.mapper.toLimits(request.limits()), request.paid(), Integer.valueOf(request.tier()),
									entitlement, request.active(), this.clock.instant(), actor.id());
							return this.mongo.insert(plan)
								.flatMap(saved -> this.catalog.reload()
									.then(this.audit.record(actor, StaffAuditService.Entry.builder()
										.action("plan.create")
										.targetType("plan")
										.targetId(code)
										.targetLabel(saved.name())
										.reason(request.reason())
										.details(snapshot(saved))
										.build()))
									.thenReturn(this.mapper.toPlan(saved)));
						})));
	}

	/** {@code GET /admin/v1/plans}. */
	public Mono<List<AdminPlanResponse>> list(StaffPrincipal principal) {
		return this.access.caller(principal, StaffRole.values())
			.map(_ -> this.catalog.all().stream().map(this.mapper::toPlan).toList());
	}

	/** {@code PUT /admin/v1/plans/{code}}: OWNER, step-up; audited {@code plan.update} with before and after. */
	public Mono<AdminPlanChangeResponse> update(StaffPrincipal principal, String code, AdminPlanUpdateRequest request) {
		return this.access.caller(principal, StaffRole.OWNER)
			.flatMap(caller -> this.mongo.findById(code, Plan.class)
				.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.PLAN_NOT_FOUND)))
				.flatMap(before -> this.access.stepUp(caller, request.totpCode())
					.flatMap(actor -> this.mongo.save(before.withName(request.name().trim())
						.withLimits(this.mapper.toLimits(request.limits()))
						.withActive(request.active())
						.withUpdatedAt(this.clock.instant())
						.withUpdatedBy(actor.id()))
						.flatMap(after -> this.catalog.reload()
							.then(this.audit.record(actor, StaffAuditService.Entry.builder()
								.action("plan.update")
								.targetType("plan")
								.targetId(code)
								.targetLabel(after.name())
								.reason(request.reason())
								.details(Map.of("before", snapshot(before), "after", snapshot(after)))
								.build()))
							.thenReturn(new AdminPlanChangeResponse(this.mapper.toPlan(before), this.mapper.toPlan(after)))))));
	}

	/** {@code GET /admin/v1/plans/{code}/prices} (money): newest first. */
	public Mono<List<AdminPriceResponse>> prices(StaffPrincipal principal, String code) {
		return this.access.caller(principal, MONEY)
			.then(Mono.fromCallable(() -> plan(code)))
			.flatMap(plan -> this.mongo.find(Query.query(Criteria.where("planCode").is(code))
				.with(Sort.by(Sort.Direction.DESC, "createdAt")), PlanPrice.class).map(this.mapper::toPrice).collectList());
	}

	/**
	 * {@code POST /admin/v1/plans/{code}/prices} (money, step-up): creates the Razorpay plan, then
	 * stores the price with its id. A Razorpay refusal is 502 and nothing is stored.
	 */
	public Mono<AdminPriceResponse> createPrice(StaffPrincipal principal, String code, AdminPriceRequest request) {
		String currency = request.currency().toUpperCase(Locale.ROOT);
		if (!"INR".equals(currency)) {
			return Mono.error(StaffAccess.badField("currency", "Razorpay currently supports INR only"));
		}
		long amountMinor = Math.multiplyExact(request.amount(), 100L);
		return this.access.caller(principal, MONEY).flatMap(caller -> Mono.fromCallable(() -> paidPlan(code))
			.flatMap(plan -> this.access.stepUp(caller, request.totpCode()).flatMap(actor -> {
				String region = request.region().toUpperCase(Locale.ROOT);
				Map<String, String> notes = Map.of("planCode", code, "region", region, "period", request.period().name());
				String description = "Dual App " + plan.name() + " (" + code + ", " + region + ", "
						+ request.period().razorpay() + ")";
				String razorpayPlanName = code.startsWith("dual_app_") ? code : "dual_app_" + code;
				log.info("Creating Razorpay price: planCode={}, razorpayName={}, region={}, period={}, currency={}, amountMinor={}",
						code, razorpayPlanName, region, request.period(), currency, amountMinor);
				return this.razorpay
					.createPlan(request.period().razorpay(), razorpayPlanName, amountMinor, currency, description, notes)
					.flatMap(created -> savePrice(actor, plan, region, request.period(), currency, amountMinor,
							created.path("id").asString(), "price.create", request.reason()));
			})));
	}

	/** {@code GET /admin/v1/razorpay/plans} (money): the account's plans no price links to yet. */
	public Mono<List<RazorpayPlanResponse>> unlinkedRazorpayPlans(StaffPrincipal principal) {
		return this.access.caller(principal, MONEY)
			.then(this.mongo.findDistinct(new Query(), "razorpayPlanId", PlanPrice.class, String.class).collectList())
			.flatMap(linked -> this.razorpay.listPlans()
				.filter(found -> !linked.contains(found.path("id").asString()))
				.map(found -> new RazorpayPlanResponse(found.path("id").asString(), found.path("item").path("name").asString(""),
						found.path("period").asString(""), found.path("item").path("amount").asLong(),
						found.path("item").path("currency").asString("")))
				.collectList());
	}

	/**
	 * {@code POST /admin/v1/plans/{code}/prices/link} (money, step-up): a price for a Razorpay plan
	 * made in the dashboard; period, currency and amount come from Razorpay.
	 */
	public Mono<AdminPriceResponse> linkPrice(StaffPrincipal principal, String code, AdminLinkPriceRequest request) {
		return this.access.caller(principal, MONEY).flatMap(caller -> Mono.fromCallable(() -> paidPlan(code))
			.flatMap(plan -> this.mongo.exists(Query.query(Criteria.where("razorpayPlanId").is(request.razorpayPlanId())), PlanPrice.class)
				.flatMap(linked -> linked
						? Mono.<AdminPriceResponse>error(StaffAccess.badField("razorpayPlanId", "is already linked to a price"))
						: this.access.stepUp(caller, request.totpCode())
							.flatMap(actor -> this.razorpay.fetchPlan(request.razorpayPlanId()).flatMap(found -> {
								BillingPeriod period = BillingPeriod.fromRazorpay(found.path("period").asString(""));
								if (period == null || found.path("interval").asInt() != 1) {
									return Mono.error(StaffAccess.badField("razorpayPlanId", "must be a monthly or yearly plan with interval 1"));
								}
								JsonNode item = found.path("item");
								return savePrice(actor, plan, request.region().toUpperCase(Locale.ROOT), period,
										item.path("currency").asString("").toUpperCase(Locale.ROOT), item.path("amount").asLong(),
										request.razorpayPlanId(), "price.link", request.reason());
							})))));
	}

	/** {@code POST /admin/v1/plans/{code}/prices/{id}/deactivate} (money): hidden from new checkouts. */
	public Mono<AdminPriceResponse> deactivatePrice(StaffPrincipal principal, String code, String id, String reason) {
		return this.access.caller(principal, MONEY)
			.flatMap(caller -> this.mongo.findOne(Query.query(Criteria.where("_id").is(id).and("planCode").is(code)), PlanPrice.class)
				.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.PRICE_NOT_FOUND)))
				.flatMap(price -> this.mongo.save(price.withActive(false)))
				.flatMap(saved -> audit(caller, "price.deactivate", saved, reason).thenReturn(this.mapper.toPrice(saved))));
	}

	/** {@code GET /admin/v1/plans/coverage} (every role): per paid active plan, regions and periods with no active price. */
	public Mono<List<PriceCoverageResponse>> coverage(StaffPrincipal principal) {
		return this.access.caller(principal, StaffRole.values())
			.then(this.mongo.findAll(PlanPrice.class).collectList())
			.map(prices -> {
				Set<String> regions = new TreeSet<>();
				regions.add(PlanPrice.FALLBACK_REGION);
				prices.forEach(price -> regions.add(price.region()));
				List<PriceCoverageResponse> result = new ArrayList<>();
				for (Plan plan : this.catalog.all()) {
					if (!plan.paid() || !plan.active()) {
						continue;
					}
					List<PriceCoverageResponse.Missing> missing = new ArrayList<>();
					for (String region : regions) {
						for (BillingPeriod period : BillingPeriod.values()) {
							boolean covered = prices.stream().anyMatch(p -> p.active() && p.planCode().equals(plan.code())
									&& p.region().equals(region) && p.period() == period);
							if (!covered) {
								missing.add(new PriceCoverageResponse.Missing(region, period));
							}
						}
					}
					result.add(new PriceCoverageResponse(plan.code(), missing));
				}
				return result;
			});
	}

	private Mono<AdminPriceResponse> savePrice(Staff actor, Plan plan, String region, BillingPeriod period, String currency,
			long amount, String razorpayPlanId, String action, String reason) {
		PlanPrice price = new PlanPrice(Ids.newId(), plan.code(), region, period, currency, amount, razorpayPlanId, true,
				this.clock.instant(), actor.id());
		return this.mongo.insert(price)
			.flatMap(saved -> audit(actor, action, saved, reason).thenReturn(this.mapper.toPrice(saved)));
	}

	private Mono<Void> audit(Staff actor, String action, PlanPrice price, String reason) {
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("priceId", price.id());
		details.put("region", price.region());
		details.put("period", price.period().name());
		details.put("currency", price.currency());
		details.put("amount", price.amount());
		details.put("razorpayPlanId", price.razorpayPlanId());
		return this.audit.record(actor, StaffAuditService.Entry.builder()
			.action(action)
			.targetType("plan")
			.targetId(price.planCode())
			.targetLabel(price.planCode())
			.reason(reason)
			.details(details)
			.build());
	}

	private Plan plan(String code) {
		return this.catalog.plan(code).orElseThrow(() -> new ApiException(ErrorCode.PLAN_NOT_FOUND));
	}

	private Plan paidPlan(String code) {
		Plan plan = plan(code);
		if (!plan.paid()) {
			throw StaffAccess.badField("code", "must be a paid plan");
		}
		return plan;
	}

	private static Map<String, Object> snapshot(Plan plan) {
		Map<String, Object> values = new LinkedHashMap<>();
		values.put("name", plan.name());
		values.put("active", plan.active());
		values.put("limits", plan.limits());
		return values;
	}

}
