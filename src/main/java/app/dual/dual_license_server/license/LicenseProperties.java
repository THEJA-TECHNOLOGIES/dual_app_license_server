package app.dual.dual_license_server.license;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** How long a license is valid ({@code exp}) and the offline grace after it ({@code grace}). */
@ConfigurationProperties("app.license")
public record LicenseProperties(@DefaultValue("7d") Duration validFor, @DefaultValue("14d") Duration grace) {
}
