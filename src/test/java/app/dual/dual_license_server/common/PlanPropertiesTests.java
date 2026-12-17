package app.dual.dual_license_server.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.Test;

import app.dual.dual_license_server.common.PlanProperties.Plan;

class PlanPropertiesTests {

	PlanProperties plans = new PlanProperties(
			Map.of("free", new Plan(1), "plus", new Plan(PlanProperties.UNLIMITED), "pro", new Plan(PlanProperties.UNLIMITED)));

	@Test
	void freeAllowsOneDevice() {
		assertThat(this.plans.maxDevices("free")).isEqualTo(1);
		assertThat(this.plans.hasUnlimitedDevices("free")).isFalse();
	}

	@Test
	void minusOneMeansUnlimited() {
		assertThat(this.plans.hasUnlimitedDevices("plus")).isTrue();
		assertThat(this.plans.hasUnlimitedDevices("pro")).isTrue();
	}

	@Test
	void unknownPlanGetsTheFreeLimit() {
		assertThat(this.plans.maxDevices("gold")).isEqualTo(1);
		assertThat(this.plans.hasUnlimitedDevices("gold")).isFalse();
	}

}
