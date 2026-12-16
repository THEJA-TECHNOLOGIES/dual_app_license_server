package app.dual.dual_license_server.common.migration;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import app.dual.dual_license_server.TestcontainersConfiguration;

@SpringBootTest
@Import({ TestcontainersConfiguration.class, MigrationRunnerTests.CountingMigrationConfig.class })
class MigrationRunnerTests {

	@Autowired
	ReactiveMongoTemplate mongo;

	@Autowired
	MigrationRunner runner;

	@Autowired
	CountingMigration counting;

	@Test
	void freshDatabaseRunsEveryMigrationOnceAndRecordsIt() {
		// The context start already ran the runner once.
		assertThat(this.counting.runs).hasValue(1);
		StepVerifier.create(this.mongo.findAll(Document.class, MigrationRunner.COLLECTION).map(d -> d.getString("_id")).collectList())
			.assertNext(ids -> assertThat(ids).contains("0001-auth-indexes", "0002-pending-sign-ins",
					"0003-users-email-partial-unique", CountingMigration.ID))
			.verifyComplete();
	}

	@Test
	void restartRunsNothing() {
		StepVerifier.create(this.runner.applyPending()).verifyComplete();
		assertThat(this.counting.runs).hasValue(1);
	}

	@Test
	void failingMigrationIsNotRecorded() {
		Migration failing = new Migration() {
			@Override
			public String id() {
				return "9998-always-fails";
			}

			@Override
			public Mono<Void> apply(ReactiveMongoTemplate mongo) {
				return Mono.error(new IllegalStateException("boom"));
			}
		};
		MigrationRunner runner = new MigrationRunner(this.mongo, List.of(failing), Clock.systemUTC());

		StepVerifier.create(runner.applyPending()).expectErrorMessage("boom").verify();
		StepVerifier.create(this.mongo.exists(Query.query(Criteria.where("_id").is(failing.id())), MigrationRunner.COLLECTION))
			.expectNext(false)
			.verifyComplete();
	}

	@Test
	void authIndexesExistIncludingTtl() {
		assertIndex("users", "email_unique_when_present", true, null);
		assertIndex("identities", "provider_subject_unique", true, null);
		assertIndex("identities", "userId", false, null);
		assertIndex("devices", "userId_installId_unique", true, null);
		assertIndex("refresh_tokens", "tokenHash_unique", true, null);
		assertIndex("refresh_tokens", "familyId", false, null);
		assertIndex("refresh_tokens", "expiresAt_ttl", false, 0L);
		assertIndex("otp_codes", "expiresAt_ttl", false, 0L);
		assertIndex("rate_limits", "expiresAt_ttl", false, 0L);
		assertIndex("pending_sign_ins", "expiresAt_ttl", false, 0L);
	}

	private void assertIndex(String collection, String name, boolean unique, Long expireAfterSeconds) {
		Flux<Document> indexes = this.mongo.getCollection(collection).flatMapMany(c -> c.listIndexes());
		StepVerifier.create(indexes.filter(i -> name.equals(i.getString("name"))).next())
			.assertNext(index -> {
				assertThat(index.getBoolean("unique", false)).as(collection + "." + name + " unique").isEqualTo(unique);
				Number ttl = index.get("expireAfterSeconds", Number.class);
				if (expireAfterSeconds == null) {
					assertThat(ttl).as(collection + "." + name + " ttl").isNull();
				}
				else {
					assertThat(ttl).as(collection + "." + name + " ttl").isNotNull();
					assertThat(ttl.longValue()).isEqualTo(expireAfterSeconds);
				}
			})
			.verifyComplete();
	}

	static class CountingMigration implements Migration {

		static final String ID = "9999-test-counter";

		final AtomicInteger runs = new AtomicInteger();

		@Override
		public String id() {
			return ID;
		}

		@Override
		public Mono<Void> apply(ReactiveMongoTemplate mongo) {
			return Mono.fromRunnable(this.runs::incrementAndGet);
		}

	}

	@TestConfiguration(proxyBeanMethods = false)
	static class CountingMigrationConfig {

		@Bean
		CountingMigration countingMigration() {
			return new CountingMigration();
		}

	}

}
