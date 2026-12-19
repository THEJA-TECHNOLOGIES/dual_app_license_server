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
	 * Seeds and loads once before the application serves anything. This blocks on purpose: it is
	 * startup, not a request path, and nothing may read limits before the copy exists (a failure
	 * stops startup rather than giving everyone {@code free}).
	 */
	@Override
	public void afterSingletonsInstantiated() {
		Flux.fromIterable(this.seed.plans().entrySet())
			.concatMap(entry -> this.mongo.insert(Plan.seed(entry.getKey(), entry.getValue(), this.clock.instant()))
				.onErrorResume(DuplicateKeyException.class, _ -> Mono.empty()))
			.then(reload())
			.block(Duration.ofSeconds(60));
	}

	/** Reads every plan into the in-memory copy. */
	public Mono<Void> reload() {
		return this.mongo.findAll(Plan.class).collectMap(Plan::code).doOnNext(this.plans::set).then();
	}

	@Scheduled(fixedDelay = 60_000, initialDelay = 60_000)
	void scheduledReload() {
		reload().subscribe(null, error -> log.warn("Could not reload plans: {}", error.toString()));
	}

	/** Limits of a plan; an unknown plan code gets the {@code free} limits. */
	public PlanProperties.Plan limits(String planCode) {
		Plan plan = this.plans.get().getOrDefault(planCode, this.plans.get().get("free"));
		if (plan == null) {
			throw new IllegalStateException("No plan '" + planCode + "' or 'free'");
		}
		return plan.limits();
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
		return Optional.ofNullable(this.plans.get().get(code));
	}

	/** Every plan, Personal first, then by code. */
	public List<Plan> all() {
		Collection<Plan> all = this.plans.get().values();
		return all.stream().sorted(Comparator.comparing(Plan::edition).thenComparing(Plan::code)).toList();
	}

}
