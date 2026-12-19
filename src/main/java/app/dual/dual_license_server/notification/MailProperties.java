package app.dual.dual_license_server.notification;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Values shared by every email ({@code app.mail.*}). {@code from} is required under {@code prod}
 * (e.g. {@code Dual App <no-reply@example.com>}); the links appear in the templates. {@code supportEmail}
 * receives Business deletion requests (none sent when empty).
 */
@ConfigurationProperties("app.mail")
public record MailProperties(String from, String logoUrl, String supportUrl, String privacyUrl, String termsUrl, String openAppUrl,
		String downloadUrl, String devicesUrl, String pricingUrl, String consoleUrl,
		String siteUrl, String supportEmail) {
}
