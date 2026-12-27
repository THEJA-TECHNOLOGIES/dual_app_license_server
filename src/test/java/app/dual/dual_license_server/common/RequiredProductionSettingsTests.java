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
			.withProperty("app.mail.from", "Dual App <no-reply@example.com>")
			.withProperty("spring.mail.host", "smtp.example.com")
			.withProperty("app.mail.site-url", "https://dualapp.theja.in")
			.withProperty("app.jwt.issuer", "https://api.dualapp.theja.in")
			.withProperty("app.razorpay.key-id", "rzp_test_x")
			.withProperty("app.razorpay.key-secret", "s")
			.withProperty("app.razorpay.webhook-secret", "w")
			.withProperty("app.revenuecat.secret-key", "sk")
			.withProperty("app.revenuecat.project-id", "proj")
			.withProperty("app.revenuecat.webhook-auth", "auth");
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
	void prodWithoutTheIssuerFailsNamingIt() {
		MockEnvironment env = prodWithAllButDataKey().withProperty("app.data-key", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=")
			.withProperty("app.jwt.issuer", "");
		assertThatIllegalStateException()
			.isThrownBy(() -> new RequiredProductionSettings().postProcessEnvironment(env, new SpringApplication()))
			.withMessageContaining("APP_JWT_ISSUER");
	}

	@Test
	void prodWithoutTheSiteUrlFailsNamingIt() {
		MockEnvironment env = prodWithAllButDataKey().withProperty("app.data-key", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=")
			.withProperty("app.mail.site-url", "");
		assertThatIllegalStateException()
			.isThrownBy(() -> new RequiredProductionSettings().postProcessEnvironment(env, new SpringApplication()))
			.withMessageContaining("APP_MAIL_SITE_URL");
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
	void prodWithTestAccountsOnFails() {
		MockEnvironment env = prodWithAllButDataKey().withProperty("app.data-key", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=")
			.withProperty("app.test-accounts.enabled", "true");
		assertThatIllegalStateException()
			.isThrownBy(() -> new RequiredProductionSettings().postProcessEnvironment(env, new SpringApplication()))
			.withMessageContaining("app.test-accounts.enabled");
	}

	@Test
	void prodWithDataKeyStarts() {
		MockEnvironment env = prodWithAllButDataKey().withProperty("app.data-key", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=");
		assertThatNoException().isThrownBy(() -> new RequiredProductionSettings().postProcessEnvironment(env, new SpringApplication()));
	}

	@Test
	void testProfileChecksTheSameSettings() {
		MockEnvironment env = prodWithAllButDataKey();
		env.setActiveProfiles("test");
		assertThatIllegalStateException()
			.isThrownBy(() -> new RequiredProductionSettings().postProcessEnvironment(env, new SpringApplication()))
			.withMessageContaining("profile 'test'")
			.withMessageContaining("APP_DATA_KEY");
	}

	@Test
	void testProfileAllowsDevTools() {
		MockEnvironment env = prodWithAllButDataKey().withProperty("app.data-key", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=")
			.withProperty("app.dev-tools.enabled", "true");
		env.setActiveProfiles("test");
		assertThatNoException().isThrownBy(() -> new RequiredProductionSettings().postProcessEnvironment(env, new SpringApplication()));
	}

}
