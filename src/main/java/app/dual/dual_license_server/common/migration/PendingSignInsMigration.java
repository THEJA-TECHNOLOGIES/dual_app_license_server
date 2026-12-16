package app.dual.dual_license_server.common.migration;

import java.time.Duration;

import org.springframework.data.domain.Sort.Direction;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/** TTL index so MongoDB deletes pending sign-ins (device-limit retries) after 5 minutes. */
@Component
class PendingSignInsMigration implements Migration {

	@Override
	public String id() {
		return "0002-pending-sign-ins";
	}

	@Override
	public Mono<Void> apply(ReactiveMongoTemplate mongo) {
		return mongo.indexOps("pending_sign_ins")
			.createIndex(new Index().on("expiresAt", Direction.ASC).expire(Duration.ZERO).named("expiresAt_ttl"))
			.then();
	}

}
