package app.dual.dual_license_server.common.migration;

import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import reactor.core.publisher.Mono;

/**
 * One versioned, run-once database change (indexes, data fixes). Declare as a Spring bean;
 * {@link MigrationRunner} applies pending ones in {@link #id()} order at startup.
 */
public interface Migration {

	/** Unique, sortable id such as {@code 0001-auth-indexes}. Never change it once released. */
	String id();

	Mono<Void> apply(ReactiveMongoTemplate mongo);

}
