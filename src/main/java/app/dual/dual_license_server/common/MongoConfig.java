package app.dual.dual_license_server.common;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.mongodb.ReactiveMongoDatabaseFactory;
import org.springframework.data.mongodb.ReactiveMongoTransactionManager;

/**
 * MongoDB settings that are not plain properties. Connection details come from the
 * environment (SPRING_MONGODB_URI); non-secret options live in application.yaml.
 */
@Configuration(proxyBeanMethods = false)
public class MongoConfig {

	/**
	 * Enables {@code @Transactional} and {@code TransactionalOperator} for multi-document
	 * writes. Requires MongoDB to run as a replica set (Atlas and Testcontainers both do).
	 */
	@Bean
	ReactiveMongoTransactionManager transactionManager(ReactiveMongoDatabaseFactory factory) {
		return new ReactiveMongoTransactionManager(factory);
	}

}
