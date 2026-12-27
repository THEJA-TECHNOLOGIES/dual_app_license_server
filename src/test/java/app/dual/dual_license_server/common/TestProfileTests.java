package app.dual.dual_license_server.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.ActiveProfiles;

import app.dual.dual_license_server.auth.AuthTestSupport;

/** The test server: same checks as prod, but API docs on and its own site, origins and secure cookie. */
@ActiveProfiles("test")
@ExtendWith(OutputCaptureExtension.class)
class TestProfileTests extends DeployedProfileTestBase {

	@Test
	void servesApiDocsAndUsesTheTestSiteValues() {
		// The first build of the API document takes several seconds.
		this.client.mutate().responseTimeout(Duration.ofSeconds(60)).build().get().uri("/v3/api-docs").exchange().expectStatus().isOk();
		assertThat(fromProfileFile("app.mail.site-url")).isEqualTo("https://test-dualapp.theja.in");
		assertThat(fromProfileFile("app.mail.console-url")).isEqualTo("https://tcd.theja.in");
		assertThat(fromProfileFile("app.admin.allowed-domain")).isEqualTo("theja.in");
		assertThat(fromProfileFile("app.admin.cookie-secure")).isEqualTo("true");
		assertThat(fromProfileFile("app.cors.allowed-origins[0]")).isEqualTo("https://test-dualapp.theja.in");
		assertThat(emailSenderName()).isEqualTo("SmtpEmailSender");
	}

	/** The real SMTP sender is in place (its host does not exist), so a try to email would be a 503. */
	@Test
	void aTestAddressSignsUpWithTheLoggedCodeAndNoEmail(CapturedOutput output) {
		String email = "testda-" + Ids.newId() + "@theja.in";
		this.client.post().uri("/v1/auth/email/start").bodyValue(Map.of("email", email, "intent", "SIGN_UP")).exchange()
			.expectStatus().isAccepted();
		assertThat(output).contains("[TEST-MAIL] skipped sign-in-code " + email);
		Matcher code = Pattern.compile("\\[OTP].*email=" + email + ", code=(\\d{6})").matcher(output.getAll());
		assertThat(code.find()).isTrue();
		this.client.post().uri("/v1/auth/email/verify")
			.bodyValue(Map.of("email", email, "code", code.group(1), "device", AuthTestSupport.device("install-1"), "displayName",
					"Test User"))
			.exchange().expectStatus().isOk().expectBody().jsonPath("$.user.email").isEqualTo(email);
	}

}
