package app.dual.dual_license_server.common.security;

import java.time.Duration;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * CORS for browser clients ({@code app.cors.*}). Mobile and desktop apps do not use CORS.
 * Under {@code prod} no origin is allowed unless {@code APP_CORS_ALLOWED_ORIGINS} is set.
 */
@ConfigurationProperties("app.cors")
public record CorsProperties(@DefaultValue List<String> allowedOrigins, @DefaultValue List<String> allowedMethods,
		@DefaultValue List<String> allowedHeaders, @DefaultValue("false") boolean allowCredentials,
		@DefaultValue("1h") Duration maxAge) {
}
