package app.dual.dual_license_server.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import reactor.core.publisher.Flux;

import app.dual.dual_license_server.common.PlanProperties;
import app.dual.dual_license_server.user.User;

/** The catalog as in production, with only {@code <edition>_<name>} codes: old codes still find the renamed plan. */
class PlanCatalogTests {

	final ReactiveMongoTemplate mongo = mock(ReactiveMongoTemplate.class);

	final PlanCatalog catalog = new PlanCatalog(new PlanProperties(Map.of()), this.mongo, Clock.systemUTC());

	static Plan plan(String code, int linkedAccounts) {
		return Plan.seed(code, new PlanProperties.Plan(1, linkedAccounts, true, true, false, 0, 0, 0), Instant.EPOCH);
	}

	@BeforeEach
	void load() {
		when(this.mongo.findAll(Plan.class)).thenReturn(Flux.just(plan("personal_free", 2), plan("personal_plus", 4),
				plan("personal_pro", -1), plan("business_free", 11), plan("business_plus", 12), plan("business_pro", 13)));
		this.catalog.afterSingletonsInstantiated();
	}

	@Test
	void anOldCodeGetsTheRenamedPlan() {
		Map.of("free", "personal_free", "plus", "personal_plus", "pro", "personal_pro", "business-free", "business_free", "business-plus",
				"business_plus", "business-pro", "business_pro")
			.forEach((old, renamed) -> {
				assertThat(this.catalog.plan(old)).isEqualTo(this.catalog.plan(renamed)).isPresent();
				assertThat(this.catalog.limits(old)).isEqualTo(this.catalog.limits(renamed));
				assertThat(this.catalog.tier(old)).isEqualTo(this.catalog.tier(renamed));
			});
		assertThat(this.catalog.isPaid("plus")).isTrue();
		assertThat(this.catalog.isPaid("business-free")).isFalse();
	}

	@Test
	void anUnknownCodeGetsItsEditionsFreeLimits() {
		assertThat(this.catalog.freePlanCode(User.Edition.PERSONAL)).isEqualTo("personal_free");
		assertThat(this.catalog.freePlanCode(User.Edition.BUSINESS)).isEqualTo("business_free");
		assertThat(this.catalog.plan("personal_gone")).isEmpty();
		assertThat(this.catalog.plan(null)).isEmpty();
		assertThat(this.catalog.limits("personal_gone").maxLinkedAccounts()).isEqualTo(2);
		assertThat(this.catalog.limits("business_gone").maxLinkedAccounts()).isEqualTo(11);
	}

}
