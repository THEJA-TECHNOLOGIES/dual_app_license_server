package app.dual.dual_license_server.common.migration;

import org.springframework.data.domain.Sort.Direction;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.data.mongodb.core.index.PartialIndexFilter;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/**
 * Replaces the unique {@code users.email} index from 0001 with a partial one that covers only
 * users who have an email. MongoDB treats a missing field as null, so the plain unique index
 * would reject the second Apple user who hid their email.
 */
@Component
class UsersEmailPartialIndexMigration implements Migration {

	@Override
	public String id() {
		return "0003-users-email-partial-unique";
	}

	@Override
	public Mono<Void> apply(ReactiveMongoTemplate mongo) {
		Index partial = new Index().on("email", Direction.ASC)
			.unique()
			.named("email_unique_when_present")
			.partial(PartialIndexFilter.of(Criteria.where("email").type(2))); // 2 = BSON string
		return mongo.indexOps("users")
			.dropIndex("email_unique")
			.onErrorResume(ex -> Mono.empty()) // already gone
			.then(mongo.indexOps("users").createIndex(partial))
			.then();
	}

}
