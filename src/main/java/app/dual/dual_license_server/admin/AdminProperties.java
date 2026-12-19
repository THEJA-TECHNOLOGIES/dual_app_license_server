package app.dual.dual_license_server.admin;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Theja Admin settings ({@code app.admin.*}). {@code allowedDomain} is required under {@code prod}.
 *
 * @param allowedDomain Google Workspace domain staff sign in with ({@code APP_ADMIN_ALLOWED_DOMAIN})
 * @param bootstrapOwnerEmail optional: while there is no OWNER, asking for a sign-in code with this
 * email creates an INVITED OWNER
 */
@ConfigurationProperties("app.admin")
public record AdminProperties(String allowedDomain, String bootstrapOwnerEmail) {
}
