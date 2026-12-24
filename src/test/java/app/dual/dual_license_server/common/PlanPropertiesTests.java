package app.dual.dual_license_server.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.io.ClassPathResource;

import app.dual.dual_license_server.common.PlanProperties.Plan;

class PlanPropertiesTests {

	PlanProperties plans = new PlanProperties(Map.of("free", new Plan(1, 2, true, true, false, 0, 0, 0), "plus",
			new Plan(PlanProperties.UNLIMITED, 4, true, true, true, 0, 0, 0), "pro",
			new Plan(PlanProperties.UNLIMITED, PlanProperties.UNLIMITED, true, true, true, 0, 0, 0)));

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
		assertThat(this.plans.limits("plus")).isEqualTo(new Plan(PlanProperties.UNLIMITED, 4, true, true, true, 0, 0, 0));
		assertThat(this.plans.limits("gold")).isEqualTo(new Plan(1, 2, true, true, false, 0, 0, 0));
	}

	@Test
	void bindsFromTestConfigApplicationYaml() throws IOException {
		var loader = new YamlPropertySourceLoader();
		var sources = new MutablePropertySources();
		loader.load("test-config", new ClassPathResource("config/application.yaml")).forEach(sources::addLast);
		var binder = new Binder(org.springframework.boot.context.properties.source.ConfigurationPropertySources.from(sources));
		PlanProperties bound = binder.bind("app", PlanProperties.class).get();
		assertThat(bound.plans()).containsKeys("free", "plus", "pro", "business-free", "business-plus", "business-pro");
		assertThat(bound.limits("plus").maxLinkedAccounts()).isEqualTo(4);
		assertThat(bound.limits("plus").appLock()).isFalse();
	}

}
