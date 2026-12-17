package app.dual.dual_license_server.common;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.mongodb.ReactiveMongoDatabaseFactory;
import org.springframework.data.mongodb.ReactiveMongoTransactionManager;
import org.springframework.transaction.ReactiveTransactionManager;
import org.springframework.transaction.reactive.TransactionalEventPublisher;
import org.springframework.transaction.reactive.TransactionalOperator;

/**
 * MongoDB settings that are not plain properties. Connection details come from the
 * environment (SPRING_MONGODB_URI); non-secret options live in application.yaml. Indexes are
 * declared on the documents and created at startup ({@code auto-index-creation: true}).
 */
@Configuration(proxyBeanMethods = false)
public class MongoConfig {

	/**
	 * Multi-document transactions for {@link TransactionalOperator}. Requires MongoDB to run as
	 * a replica set (Atlas and Testcontainers both do).
	 */
	@Bean
	ReactiveMongoTransactionManager transactionManager(ReactiveMongoDatabaseFactory factory) {
		return new ReactiveMongoTransactionManager(factory);
	}

	@Bean
	TransactionalOperator transactionalOperator(ReactiveTransactionManager transactionManager) {
		return TransactionalOperator.create(transactionManager);
	}

	/**
	 * Publishes events tied to the current reactive transaction, so
	 * {@code @TransactionalEventListener(phase = AFTER_COMMIT)} runs only after it commits.
	 */
	@Bean
	TransactionalEventPublisher transactionalEventPublisher(ApplicationEventPublisher publisher) {
		return new TransactionalEventPublisher(publisher);
	}

}
