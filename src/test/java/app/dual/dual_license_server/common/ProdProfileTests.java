package app.dual.dual_license_server.common;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

/** Production: no API docs, production site and origins, secure cookie; an env var still wins. */
@ActiveProfiles("prod")
@TestPropertySource(properties = "app.mail.support-url=https://override.example/support")
class ProdProfileTests extends DeployedProfileTestBase {

	@Test
	void hidesApiDocsAndUsesTheProductionValues() {
		this.client.get().uri("/v3/api-docs").exchange().expectStatus().isUnauthorized();
		assertThat(this.environment.getProperty("app.mail.site-url")).isEqualTo("https://dualapp.theja.in");
		assertThat(this.environment.getProperty("app.mail.console-url")).isEqualTo("https://console.dualapp.theja.in");
		assertThat(this.environment.getProperty("app.admin.cookie-secure", Boolean.class)).isTrue();
		assertThat(this.environment.getProperty("app.cors.allowed-origins[0]")).isEqualTo("https://dualapp.theja.in");
		assertThat(this.environment.getProperty("app.mail.support-url")).isEqualTo("https://override.example/support");
		assertThat(emailSenderName()).isEqualTo("SmtpEmailSender");
	}

}
