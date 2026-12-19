package app.dual.dual_license_server.admin;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Theja Admin settings ({@code app.admin.*}). {@code allowedDomain} is required under {@code prod}.
 *
 * @param allowedDomain Google Workspace domain staff sign in with ({@code APP_ADMIN_ALLOWED_DOMAIN})
 * @param bootstrapOwnerEmail optional: while there is no OWNER, asking for a sign-in code with this
 * email creates an INVITED OWNER
 * @param cookieSecure {@code Secure} flag of the admin refresh cookie (default true; its name is then
 * {@code __Secure-theja_admin_rt}, else {@code theja_admin_rt})
 */
@ConfigurationProperties("app.admin")
public record AdminProperties(String allowedDomain, String bootstrapOwnerEmail,
		@DefaultValue("true") boolean cookieSecure) {
}
