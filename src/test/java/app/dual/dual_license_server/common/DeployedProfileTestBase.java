package app.dual.dual_license_server.common;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.Environment;
import org.springframework.core.env.PropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

import app.dual.dual_license_server.TestcontainersConfiguration;
import app.dual.dual_license_server.common.security.TestSigningKeys;
import app.dual.dual_license_server.notification.EmailSender;

/**
 * Starts the app under a deployed profile (test or prod) with the settings a server's env file
 * gives (present before startup, as env vars are); the profile file supplies the rest. MongoDB
 * comes from Testcontainers (its connection wins over the placeholder URI). The signing key is
 * generated per run and passed as a system property. No email is sent.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT,
		properties = { "spring.mongodb.uri=mongodb://placeholder/x", "app.jwt.issuer=https://api.example.test",
				"app.auth.code-pepper=pepper", "app.auth.google.client-ids=test-client.apps.googleusercontent.com",
				"app.auth.apple.audiences=app.dual.test", "app.data-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
				"spring.mail.host=smtp.example.com", "app.razorpay.key-id=rzp_test_x", "app.razorpay.key-secret=s",
				"app.razorpay.webhook-secret=w", "app.revenuecat.secret-key=sk", "app.revenuecat.project-id=proj",
				"app.revenuecat.webhook-auth=auth" })
@AutoConfigureWebTestClient
@Import(TestcontainersConfiguration.class)
abstract class DeployedProfileTestBase {

	private static final String SIGNING_KEY = "app.jwt.signing-key";

	@Autowired
	WebTestClient client;

	@Autowired
	Environment environment;

	@Autowired
	ApplicationContext context;

	/** Runs before each class's context starts, so every subclass gets the key. */
	@BeforeAll
	static void setSigningKey() {
		System.setProperty(SIGNING_KEY, TestSigningKeys.generate("profile-test").toJSONString());
	}

	@AfterAll
	static void clearSigningKey() {
		System.clearProperty(SIGNING_KEY);
	}

	String emailSenderName() {
		return this.context.getBean(EmailSender.class).getClass().getSimpleName();
	}

	/**
	 * A value as the active profile's file gives it. Env vars rightly override the file, and a
	 * CI runner or a developer machine may set some (APP_MAIL_SITE_URL, ...), so the file's own
	 * values are read from its property source rather than from the merged environment.
	 */
	String fromProfileFile(String key) {
		String file = "application-" + this.environment.getActiveProfiles()[0] + ".yaml";
		for (PropertySource<?> source : ((ConfigurableEnvironment) this.environment).getPropertySources()) {
			if (source.getName().contains(file)) {
				Object value = source.getProperty(key);
				return (value != null) ? value.toString() : null;
			}
		}
		throw new IllegalStateException(file + " was not loaded");
	}

}
