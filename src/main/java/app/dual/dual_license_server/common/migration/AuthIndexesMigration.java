package app.dual.dual_license_server.common.migration;

import java.time.Duration;

import org.springframework.data.domain.Sort.Direction;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Indexes for the phase-2 auth collections. TTL indexes ({@code expireAfter 0}) make MongoDB
 * delete refresh tokens, sign-in codes and rate-limit counters once {@code expiresAt} passes.
 */
@Component
class AuthIndexesMigration implements Migration {

	@Override
	public String id() {
		return "0001-auth-indexes";
	}

	@Override
	public Mono<Void> apply(ReactiveMongoTemplate mongo) {
		return Flux.concat(
				create(mongo, "users", new Index().on("email", Direction.ASC).unique().named("email_unique")),

				create(mongo, "identities", new Index().on("provider", Direction.ASC).on("subject", Direction.ASC)
					.unique().named("provider_subject_unique")),
				create(mongo, "identities", new Index().on("userId", Direction.ASC).named("userId")),

				create(mongo, "devices", new Index().on("userId", Direction.ASC).on("installId", Direction.ASC)
					.unique().named("userId_installId_unique")),
				// No separate userId index: the compound index above already serves userId lookups.

				create(mongo, "refresh_tokens", new Index().on("tokenHash", Direction.ASC).unique().named("tokenHash_unique")),
				create(mongo, "refresh_tokens", new Index().on("familyId", Direction.ASC).named("familyId")),
				create(mongo, "refresh_tokens", ttl()),

				create(mongo, "otp_codes", ttl()),

				create(mongo, "rate_limits", ttl()))
			.then();
	}

	private static Index ttl() {
		return new Index().on("expiresAt", Direction.ASC).expire(Duration.ZERO).named("expiresAt_ttl");
	}

	private static Mono<String> create(ReactiveMongoTemplate mongo, String collection, Index index) {
		return mongo.indexOps(collection).createIndex(index);
	}

}
