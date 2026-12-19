package app.dual.dual_license_server.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.ActiveProfiles;

/** The test server: same checks as prod, but API docs on and its own site, origins and secure cookie. */
@ActiveProfiles("test")
class TestProfileTests extends DeployedProfileTestBase {

	@Test
	void servesApiDocsAndUsesTheTestSiteValues() {
		// The first build of the API document takes several seconds.
		this.client.mutate().responseTimeout(Duration.ofSeconds(60)).build().get().uri("/v3/api-docs").exchange().expectStatus().isOk();
		assertThat(this.environment.getProperty("app.mail.site-url")).isEqualTo("https://test-dualapp.theja.in");
		assertThat(this.environment.getProperty("app.mail.console-url")).isEqualTo("https://test-console.dualapp.theja.in");
		assertThat(this.environment.getProperty("app.admin.allowed-domain")).isEqualTo("theja.in");
		assertThat(this.environment.getProperty("app.admin.cookie-secure", Boolean.class)).isTrue();
		assertThat(this.environment.getProperty("app.cors.allowed-origins[0]")).isEqualTo("https://test-dualapp.theja.in");
		assertThat(emailSenderName()).isEqualTo("SmtpEmailSender");
	}

}
