package app.dual.dual_license_server.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.atomic.AtomicInteger;

import com.mongodb.MongoException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.reactive.AbstractReactiveTransactionManager;
import org.springframework.transaction.reactive.GenericReactiveTransaction;
import org.springframework.transaction.reactive.TransactionSynchronizationManager;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import app.dual.dual_license_server.TestcontainersConfiguration;

/** The application's transactional operator retries a transaction that fails as transient. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class MongoTransactionRetryTests {

	@Autowired
	TransactionalOperator transactional;

	@Test
	void transientErrorOnTheFirstAttemptIsRetriedAndTheSecondSucceeds() {
		AtomicInteger attempts = new AtomicInteger();
		Mono<String> work = Mono.defer(() -> {
			if (attempts.incrementAndGet() == 1) {
				MongoException conflict = new MongoException(112, "WriteConflict");
				conflict.addLabel(MongoException.TRANSIENT_TRANSACTION_ERROR_LABEL);
				// As Spring's exception translation delivers it: the driver error is the cause.
				return Mono.error(new DataIntegrityViolationException("write conflict", conflict));
			}
			return Mono.just("committed");
		});

		StepVerifier.create(this.transactional.transactional(work)).expectNext("committed").verifyComplete();
		assertThat(attempts).hasValue(2);
	}

	/**
	 * The commit itself fails as transient after the body has produced its value: only the value
	 * of the attempt that committed reaches the caller (it used to arrive twice, so
	 * {@code transactional(Mono)} failed with "Source emitted more than one item").
	 */
	@Test
	void transientErrorAtCommitIsRetriedAndTheValueArrivesOnce() {
		AtomicInteger commits = new AtomicInteger();
		AtomicInteger attempts = new AtomicInteger();
		TransactionalOperator operator = new MongoConfig().transactionalOperator(new AbstractReactiveTransactionManager() {
			@Override
			protected Object doGetTransaction(TransactionSynchronizationManager synchronizations) {
				return new Object();
			}

			@Override
			protected Mono<Void> doBegin(TransactionSynchronizationManager synchronizations, Object transaction,
					TransactionDefinition definition) {
				return Mono.empty();
			}

			@Override
			protected Mono<Void> doCommit(TransactionSynchronizationManager synchronizations,
					GenericReactiveTransaction status) {
				if (commits.incrementAndGet() == 1) {
					MongoException conflict = new MongoException(112, "WriteConflict");
					conflict.addLabel(MongoException.TRANSIENT_TRANSACTION_ERROR_LABEL);
					return Mono.error(conflict);
				}
				return Mono.empty();
			}

			@Override
			protected Mono<Void> doRollback(TransactionSynchronizationManager synchronizations,
					GenericReactiveTransaction status) {
				return Mono.empty();
			}
		});

		StepVerifier.create(operator.transactional(Mono.fromCallable(attempts::incrementAndGet)))
			.expectNext(2)
			.verifyComplete();
		assertThat(commits).hasValue(2);
	}

}
