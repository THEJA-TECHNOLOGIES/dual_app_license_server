package app.dual.dual_license_server.admin;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Theja Admin analytics.
 *
 * @param nightlyEnabled the 02:00 IST {@code daily_stats} job and the startup fill (off in tests)
 * @param cacheTtl how long a live dashboard or analytics answer is reused in memory (0 = never)
 */
@ConfigurationProperties("app.analytics")
public record AnalyticsProperties(@DefaultValue("true") boolean nightlyEnabled, @DefaultValue("5m") Duration cacheTtl) {
}
