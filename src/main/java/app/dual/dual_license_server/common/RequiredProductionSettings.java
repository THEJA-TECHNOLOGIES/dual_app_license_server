package app.dual.dual_license_server.common;

import java.util.Arrays;
import java.util.List;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.util.StringUtils;

/**
 * With the {@code prod} or {@code test} profile (a deployed server), refuses to start when a
 * required setting is missing,
 * instead of falling back to a default such as a MongoDB on localhost. Runs before any
 * bean is created, so the error names the missing variable rather than a driver failure.
 */
public class RequiredProductionSettings implements EnvironmentPostProcessor, Ordered {

	/** Property name, and the environment variable that usually supplies it. */
	private record Setting(String property, String envVar) {
	}

	private static final List<Setting> REQUIRED = List.of(
			new Setting("spring.mongodb.uri", "SPRING_MONGODB_URI"),
			new Setting("app.jwt.signing-key", "APP_JWT_SIGNING_KEY"),
			new Setting("app.jwt.issuer", "APP_JWT_ISSUER"),
			new Setting("app.auth.code-pepper", "APP_AUTH_CODE_PEPPER"),
			new Setting("app.auth.google.client-ids", "APP_AUTH_GOOGLE_CLIENT_IDS"),
			new Setting("app.auth.apple.audiences", "APP_AUTH_APPLE_AUDIENCES"),
			new Setting("app.data-key", "APP_DATA_KEY"),
			new Setting("app.admin.allowed-domain", "APP_ADMIN_ALLOWED_DOMAIN"),
			new Setting("app.mail.from", "APP_MAIL_FROM"),
			new Setting("app.mail.site-url", "APP_MAIL_SITE_URL"),
			new Setting("spring.mail.host", "SPRING_MAIL_HOST"),
			new Setting("app.razorpay.key-id", "APP_RAZORPAY_KEY_ID"),
			new Setting("app.razorpay.key-secret", "APP_RAZORPAY_KEY_SECRET"),
			new Setting("app.razorpay.webhook-secret", "APP_RAZORPAY_WEBHOOK_SECRET"),
			new Setting("app.revenuecat.secret-key", "APP_REVENUECAT_SECRET_KEY"),
			new Setting("app.revenuecat.project-id", "APP_REVENUECAT_PROJECT_ID"),
			new Setting("app.revenuecat.webhook-auth", "APP_REVENUECAT_WEBHOOK_AUTH"));

	@Override
	public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
		List<String> active = Arrays.asList(environment.getActiveProfiles());
		String profile = active.contains("prod") ? "prod" : active.contains("test") ? "test" : null;
		if (profile == null) {
			return;
		}
		List<String> missing = REQUIRED.stream()
			.filter(setting -> !StringUtils.hasText(environment.getProperty(setting.property())))
			.map(setting -> setting.envVar() + " (" + setting.property() + ")")
			.toList();
		if (!missing.isEmpty()) {
			throw new IllegalStateException(
					"Missing required setting(s) for profile '" + profile + "': " + String.join(", ", missing));
		}
		// Dev tools are allowed on the test server, never in production.
		if ("prod".equals(profile) && Boolean.parseBoolean(environment.getProperty("app.dev-tools.enabled", "false"))) {
			throw new IllegalStateException("app.dev-tools.enabled must not be true under profile 'prod'");
		}
		if ("prod".equals(profile) && Boolean.parseBoolean(environment.getProperty("app.test-accounts.enabled", "false"))) {
			throw new IllegalStateException("app.test-accounts.enabled must not be true under profile 'prod'");
		}
	}

	@Override
	public int getOrder() {
		// After config data (application.yaml, profiles) has been loaded.
		return Ordered.LOWEST_PRECEDENCE;
	}

}
