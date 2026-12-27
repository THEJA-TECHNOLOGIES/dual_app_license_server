package app.dual.dual_license_server.billing;

import java.time.Clock;
import java.time.Duration;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.common.PlanProperties;
import app.dual.dual_license_server.user.User;

/**
 * Plan limits from the {@code plans} collection, served from an in-memory copy. At startup any
 * plan missing from the collection is inserted from {@code app.plans} (an existing one is never
 * changed); after that the database is the source of truth. The copy is reloaded every 60
 * seconds and after every edit, so several instances agree within a minute. Same methods as
 * {@link PlanProperties}: an unknown plan code gets the {@code free} limits.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PlanCatalog implements SmartInitializingSingleton {

	private final PlanProperties seed;

	private final ReactiveMongoTemplate mongo;

	private final Clock clock;

	private final AtomicReference<Map<String, Plan>> plans = new AtomicReference<>(Map.of());

	/**
	 * Loads plans from MongoDB once before serving requests. If {@code app.plans} is
	 * configured (e.g. in test profiles), missing entries are seeded; in production all
	 * plans come from the {@code plans} collection.
	 */
	@Override
	public void afterSingletonsInstantiated() {
		Map<String, PlanProperties.Plan> seedPlans = (this.seed != null && this.seed.plans() != null)
				? this.seed.plans() : Map.of();
		Flux.fromIterable(seedPlans.entrySet())
			.concatMap(entry -> this.mongo.insert(Plan.seed(entry.getKey(), entry.getValue(), this.clock.instant()))
				.onErrorResume(DuplicateKeyException.class, _ -> Mono.empty()))
			.then(reload())
			.block(Duration.ofSeconds(60));
	}

	/** Reads every plan into the in-memory copy. */
	public Mono<Void> reload() {
		return this.mongo.findAll(Plan.class).collectMap(Plan::code).doOnNext(loaded -> {
			this.plans.set(loaded);
			log.info("PlanCatalog loaded {} plan(s): {}", loaded.size(), loaded.keySet());
		}).then();
	}

	@Scheduled(fixedDelay = 60_000, initialDelay = 60_000)
	void scheduledReload() {
		reload().subscribe(null, error -> log.warn("Could not reload plans: {}", error.toString()));
	}

	/**
	 * Limits of a plan; an unknown plan code gets the edition's free plan. With no free plan in the
	 * database either, nothing is allowed ({@link PlanProperties.Plan#NONE}) and an error is logged.
	 */
	public PlanProperties.Plan limits(String planCode) {
		Plan exact = find(planCode);
		if (exact != null) {
			return exact.limits();
		}
		User.Edition edition = (planCode != null && planCode.startsWith("business")) ? User.Edition.BUSINESS
				: User.Edition.PERSONAL;
		return freePlan(edition).map(Plan::limits).orElseGet(() -> {
			log.error("No plan '{}' and no free {} plan in the database: nothing is allowed until an admin creates one",
					planCode, edition);
			return PlanProperties.Plan.NONE;
		});
	}

	/** The free plan for an edition, if configured in the database. */
	public Optional<Plan> freePlan(User.Edition edition) {
		return this.plans.get()
			.values()
			.stream()
			.filter(p -> p.edition() == edition && !p.paid())
			.sorted(Comparator.comparing(Plan::tier).thenComparing(Plan::code))
			.findFirst();
	}

	/** The free plan code for an edition (defaults to {@code personal_free} / {@code business_free} if none in DB). */
	public String freePlanCode(User.Edition edition) {
		return freePlan(edition).map(Plan::code)
			.orElse(edition == User.Edition.BUSINESS ? "business_free" : "personal_free");
	}

	/** Whether a plan code is a paid plan. */
	public boolean isPaid(String planCode) {
		return plan(planCode).map(Plan::paid).orElse(false);
	}

	/**
	 * The seats a Business has: on a paid plan those bought, at least the plan's included seats (its
	 * minimum); on a free plan with included seats just those, so seats kept from an ended plan don't count.
	 */
	public int seats(String planCode, int bought) {
		int included = limits(planCode).includedSeats();
		return (included > 0 && !isPaid(planCode)) ? included : Math.max(included, bought);
	}

	/** Tier rank for upgrade/downgrade ordering. */
	public int tier(String planCode) {
		return plan(planCode).map(Plan::tier).orElse(0);
	}

	/** Device limit for a plan, or {@value PlanProperties#UNLIMITED}; an unknown plan code gets the {@code free} limit. */
	public int maxDevices(String planCode) {
		return limits(planCode).maxDevices();
	}

	public boolean hasUnlimitedDevices(String planCode) {
		return maxDevices(planCode) < 0;
	}

	/** The stored plan, if any. */
	public Optional<Plan> plan(String code) {
		return Optional.ofNullable(find(code));
	}

	/** The stored plan's code (an old {@code pro} gives {@code personal_pro}), or {@code code} itself when no plan is found. */
	public String canonicalCode(String code) {
		Plan found = find(code);
		return (found != null) ? found.code() : code;
	}

	/**
	 * Codes used before plans were renamed to {@code <edition>_<name>}. Users, Businesses and
	 * subscriptions stored with one of these still get the renamed plan.
	 */
	private static final Map<String, String> LEGACY_CODES = Map.of("free", "personal_free", "plus", "personal_plus", "pro",
			"personal_pro", "business-free", "business_free", "business-plus", "business_plus", "business-pro", "business_pro");

	/** The plan with this code, else the renamed plan for an old code, else null. */
	private Plan find(String code) {
		if (code == null) {
			return null;
		}
		Map<String, Plan> loaded = this.plans.get();
		Plan exact = loaded.get(code);
		if (exact != null) {
			return exact;
		}
		String renamed = LEGACY_CODES.get(code);
		return (renamed != null) ? loaded.get(renamed) : null;
	}

	/** Every plan, Personal first, then by code. */
	public List<Plan> all() {
		Collection<Plan> all = this.plans.get().values();
		return all.stream().sorted(Comparator.comparing(Plan::edition).thenComparing(Plan::code)).toList();
	}

}
