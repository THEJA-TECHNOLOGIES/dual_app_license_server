package app.dual.dual_license_server.admin;

import java.util.List;
import java.util.Locale;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.boot.context.properties.bind.Name;

/**
 * Theja Admin settings ({@code app.admin.*}). {@code allowed-domain} is required under {@code prod}.
 *
 * @param allowedDomains email domains staff may use, one or several separated by commas
 * ({@code app.admin.allowed-domain}, {@code APP_ADMIN_ALLOWED_DOMAIN})
 * @param bootstrapOwnerEmail optional: while there is no OWNER, asking for a sign-in code with this
 * email creates an INVITED OWNER (its domain must be allowed too)
 * @param cookieSecure {@code Secure} flag of the admin refresh cookie (default true; its name is then
 * {@code __Secure-theja_admin_rt}, else {@code theja_admin_rt})
 * @param requireTotp every staff member must set up an authenticator at sign-in (default false: they choose)
 */
@ConfigurationProperties("app.admin")
public record AdminProperties(@Name("allowed-domain") List<String> allowedDomains, String bootstrapOwnerEmail,
		@DefaultValue("true") boolean cookieSecure, boolean requireTotp) {

	public AdminProperties {
		allowedDomains = (allowedDomains == null) ? List.of() : allowedDomains.stream()
			.map(domain -> domain.trim().toLowerCase(Locale.ROOT))
			.filter(domain -> !domain.isEmpty())
			.toList();
	}

	/** Whether staff may use this (normalized) email. */
	boolean allows(String normalizedEmail) {
		return this.allowedDomains.stream().anyMatch(domain -> normalizedEmail.endsWith("@" + domain));
	}

	/** The error for an email that {@link #allows} refuses, e.g. "Use an email from theja.in or theja.com". */
	String domainHint() {
		if (this.allowedDomains.isEmpty()) {
			return "No staff email domain is set up";
		}
		int last = this.allowedDomains.size() - 1;
		return "Use an email from " + ((last == 0) ? "" : String.join(", ", this.allowedDomains.subList(0, last)) + " or ")
				+ this.allowedDomains.get(last);
	}

}
