package app.dual.dual_license_server.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.Test;

import app.dual.dual_license_server.common.PlanProperties.Plan;

class PlanPropertiesTests {

	PlanProperties plans = new PlanProperties(Map.of("free", new Plan(1, 2, true, true, false), "plus",
			new Plan(PlanProperties.UNLIMITED, 4, true, true, true), "pro",
			new Plan(PlanProperties.UNLIMITED, PlanProperties.UNLIMITED, true, true, true)));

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

	@Test
	void limitsOfAPlanAndFreeForAnUnknownCode() {
		assertThat(this.plans.limits("plus")).isEqualTo(new Plan(PlanProperties.UNLIMITED, 4, true, true, true));
		assertThat(this.plans.limits("gold")).isEqualTo(new Plan(1, 2, true, true, false));
	}

}
