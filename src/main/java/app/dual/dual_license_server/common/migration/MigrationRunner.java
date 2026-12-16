package app.dual.dual_license_server.common.migration;

import java.time.Clock;
import java.time.Duration;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.bson.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Applies pending {@link Migration}s in id order at startup and records each in the
 * {@code migrations} collection. A failure stops startup and the failed id is not recorded.
 * <p>
 * Runs as an {@link ApplicationRunner}, which Spring Boot calls before it marks the app
 * ready, so readiness stays DOWN until every migration has succeeded.
 * <p>
 * Assumes a single instance starts at a time; add a lock document before scaling out.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class MigrationRunner implements ApplicationRunner {

	static final String COLLECTION = "migrations";

	/** Startup gives up (and fails) if migrations take longer than this. */
	static final Duration TIMEOUT = Duration.ofMinutes(2);

	private static final Logger log = LoggerFactory.getLogger(MigrationRunner.class);

	private final ReactiveMongoTemplate mongo;

	private final List<Migration> migrations;

	private final Clock clock;

	public MigrationRunner(ReactiveMongoTemplate mongo, List<Migration> migrations, Clock clock) {
		this.mongo = mongo;
		this.migrations = sortedAndUnique(migrations);
		this.clock = clock;
	}

	@Override
	public void run(ApplicationArguments args) {
		// Blocking on purpose: this runs once on the startup thread, never on a request
		// path, and startup must not finish (or report ready) before migrations are done.
		// The timeout stops a hung database from blocking startup forever.
		applyPending().block(TIMEOUT);
	}

	/** Applies every migration not yet recorded, one after another. */
	public Mono<Void> applyPending() {
		return Flux.fromIterable(this.migrations).concatMap(this::applyIfPending).then();
	}

	private Mono<Void> applyIfPending(Migration migration) {
		Query recorded = Query.query(Criteria.where("_id").is(migration.id()));
		return this.mongo.exists(recorded, COLLECTION).flatMap(done -> {
			if (done) {
				return Mono.empty();
			}
			log.info("Applying migration {}", migration.id());
			Document record = new Document("_id", migration.id()).append("appliedAt", Date.from(this.clock.instant()));
			return migration.apply(this.mongo)
				.then(this.mongo.insert(record, COLLECTION))
				.doOnError(ex -> log.error("Migration {} failed", migration.id(), ex))
				.then();
		});
	}

	private static List<Migration> sortedAndUnique(List<Migration> migrations) {
		Map<String, Long> counts = migrations.stream()
			.collect(Collectors.groupingBy(Migration::id, Collectors.counting()));
		List<String> duplicates = counts.entrySet().stream().filter(e -> e.getValue() > 1).map(Map.Entry::getKey).toList();
		if (!duplicates.isEmpty()) {
			throw new IllegalStateException("Duplicate migration ids: " + duplicates);
		}
		return migrations.stream().sorted(Comparator.comparing(Migration::id)).toList();
	}

}
