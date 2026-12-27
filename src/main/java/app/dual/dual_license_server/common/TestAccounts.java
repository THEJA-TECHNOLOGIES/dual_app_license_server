package app.dual.dual_license_server.common;

import java.util.regex.Pattern;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Test accounts ({@code app.test-accounts.*}): while {@code enabled} (local and test only; startup
 * fails with it under {@code prod}), addresses matching {@code emailPattern} are never emailed, their
 * codes and invite links are logged instead, and Theja Admin can reset them.
 */
@ConfigurationProperties("app.test-accounts")
public record TestAccounts(boolean enabled, @DefaultValue("(?i)^testda[^@]*@theja\\.in$") Pattern emailPattern) {

	/** The one check for a test address: true only when enabled and the whole email matches. */
	public boolean isTest(String email) {
		return this.enabled && email != null && this.emailPattern.matcher(email).matches();
	}

}
