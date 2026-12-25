package app.dual.dual_license_server.billing;

import java.time.Duration;
import java.util.Map;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code app.revenuecat.*}: the API v2 secret key, project id and webhook {@code Authorization}
 * value (environment only, required under {@code prod} and {@code test}), whether sandbox
 * purchases count, the API base URL, how long to wait for an answer, and RevenueCat entitlement
 * lookup key → plan code. The secrets never appear in {@link #toString()}.
 */
@ConfigurationProperties("app.revenuecat")
public record RevenueCatProperties(String secretKey, String projectId, String webhookAuth, boolean allowSandbox,
		@DefaultValue("https://api.revenuecat.com") String baseUrl, @DefaultValue("10s") Duration responseTimeout,
		Map<String, String> entitlements) {

	public RevenueCatProperties {
		entitlements = (entitlements == null) ? Map.of() : Map.copyOf(entitlements);
	}

	@Override
	public String toString() {
		return "RevenueCatProperties[projectId=" + this.projectId + ", allowSandbox=" + this.allowSandbox + ", baseUrl="
				+ this.baseUrl + ", entitlements=" + this.entitlements + "]";
	}

}
