package app.dual.dual_license_server.common;

import java.time.Duration;

import com.mongodb.MongoException;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.mongodb.ReactiveMongoDatabaseFactory;
import org.springframework.data.mongodb.ReactiveMongoTransactionManager;
import org.springframework.transaction.ReactiveTransactionManager;
import org.springframework.transaction.reactive.TransactionCallback;
import org.springframework.transaction.reactive.TransactionalEventPublisher;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Flux;
import reactor.util.retry.Retry;

/**
 * MongoDB settings that are not plain properties. Connection details come from the
 * environment (SPRING_MONGODB_URI); non-secret options live in application.yaml. Indexes are
 * declared on the documents and created at startup ({@code auto-index-creation: true}).
 */
@Configuration(proxyBeanMethods = false)
public class MongoConfig {

	/**
	 * Up to 3 attempts in all (backoff 50 ms, then 100 ms), only for errors MongoDB labels
	 * {@code TransientTransactionError} (e.g. a write conflict); the last error is rethrown.
	 */
	static final Retry TRANSIENT_TRANSACTION_RETRY = Retry.backoff(2, Duration.ofMillis(50))
		.maxBackoff(Duration.ofMillis(200))
		.jitter(0)
		.filter(MongoConfig::isTransientTransactionError)
		.onRetryExhaustedThrow((_, signal) -> signal.failure());

	/**
	 * Multi-document transactions for {@link TransactionalOperator}. Requires MongoDB to run as
	 * a replica set (Atlas and Testcontainers both do).
	 */
	@Bean
	ReactiveMongoTransactionManager transactionManager(ReactiveMongoDatabaseFactory factory) {
		return new ReactiveMongoTransactionManager(factory);
	}

	/**
	 * Every transaction is retried as a whole (a new transaction per attempt) when it fails with
	 * {@code TransientTransactionError}; see {@link #TRANSIENT_TRANSACTION_RETRY}. Overriding
	 * {@code execute} covers {@code transactional(Mono)} and {@code transactional(Flux)} too.
	 */
	@Bean
	TransactionalOperator transactionalOperator(ReactiveTransactionManager transactionManager) {
		TransactionalOperator operator = TransactionalOperator.create(transactionManager);
		return new TransactionalOperator() {
			@Override
			public <T> Flux<T> execute(TransactionCallback<T> action) {
				// execute(...) emits the body's values before the commit runs. If the commit then
				// fails as transient, a retry would emit them again (transactional(Mono) then fails
				// with "Source emitted more than one item"), so only a committed attempt's values
				// are passed on.
				return operator.execute(action).collectList().retryWhen(TRANSIENT_TRANSACTION_RETRY)
					.flatMapIterable(values -> values);
			}
		};
	}

	/** True if the error, or one of its causes (Spring wraps driver errors), has the label. */
	static boolean isTransientTransactionError(Throwable error) {
		for (Throwable e = error; e != null; e = e.getCause()) {
			if (e instanceof MongoException mongo && mongo.hasErrorLabel(MongoException.TRANSIENT_TRANSACTION_ERROR_LABEL)) {
				return true;
			}
		}
		return false;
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
