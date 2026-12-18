package app.dual.dual_license_server.admin;

import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Theja Admin settings ({@code app.admin.*}). {@code allowedDomain} and {@code googleClientIds}
 * are required under {@code prod}.
 *
 * @param allowedDomain Google Workspace domain staff sign in with ({@code APP_ADMIN_ALLOWED_DOMAIN})
 * @param googleClientIds audiences of the admin web client's Google ID tokens
 * @param bootstrapOwnerEmail optional: the first Google sign-in with this email becomes an INVITED
 * OWNER while there is no OWNER
 * @param allowedIps optional CIDR list for every {@code /admin/v1/**} request; empty allows all
 * @param consoleUrl Theja Admin web address, used in staff invite emails
 */
@ConfigurationProperties("app.admin")
public record AdminProperties(String allowedDomain, @DefaultValue List<String> googleClientIds, String bootstrapOwnerEmail,
		@DefaultValue List<String> allowedIps, String consoleUrl) {
}
