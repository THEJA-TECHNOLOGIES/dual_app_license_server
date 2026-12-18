package app.dual.dual_license_server.common;

import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatNoException;

import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.mock.env.MockEnvironment;

class RequiredProductionSettingsTests {

	static MockEnvironment prodWithAllButDataKey() {
		MockEnvironment env = new MockEnvironment().withProperty("spring.mongodb.uri", "mongodb://db/x")
			.withProperty("app.jwt.signing-key", "{}")
			.withProperty("app.auth.code-pepper", "p")
			.withProperty("app.auth.google.client-ids", "g")
			.withProperty("app.auth.apple.audiences", "a")
			.withProperty("app.admin.allowed-domain", "theja.in")
			.withProperty("app.admin.google-client-ids", "admin");
		env.setActiveProfiles("prod");
		return env;
	}

	@Test
	void prodWithoutDataKeyFailsNamingIt() {
		assertThatIllegalStateException()
			.isThrownBy(() -> new RequiredProductionSettings().postProcessEnvironment(prodWithAllButDataKey(), new SpringApplication()))
			.withMessageContaining("APP_DATA_KEY");
	}

	@Test
	void prodWithoutTheAdminDomainFailsNamingIt() {
		MockEnvironment env = prodWithAllButDataKey().withProperty("app.data-key", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=")
			.withProperty("app.admin.allowed-domain", "");
		assertThatIllegalStateException()
			.isThrownBy(() -> new RequiredProductionSettings().postProcessEnvironment(env, new SpringApplication()))
			.withMessageContaining("APP_ADMIN_ALLOWED_DOMAIN");
	}

	@Test
	void prodWithDevToolsOnFails() {
		MockEnvironment env = prodWithAllButDataKey().withProperty("app.data-key", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=")
			.withProperty("app.dev-tools.enabled", "true");
		assertThatIllegalStateException()
			.isThrownBy(() -> new RequiredProductionSettings().postProcessEnvironment(env, new SpringApplication()))
			.withMessageContaining("app.dev-tools.enabled");
	}

	@Test
	void prodWithDataKeyStarts() {
		MockEnvironment env = prodWithAllButDataKey().withProperty("app.data-key", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=");
		assertThatNoException().isThrownBy(() -> new RequiredProductionSettings().postProcessEnvironment(env, new SpringApplication()));
	}

}
