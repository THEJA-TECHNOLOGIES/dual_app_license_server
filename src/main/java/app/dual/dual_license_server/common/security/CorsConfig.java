package app.dual.dual_license_server.common.security;

import java.util.List;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.reactive.CorsConfigurationSource;
import org.springframework.web.cors.reactive.UrlBasedCorsConfigurationSource;

/**
 * CORS rules from {@link CorsProperties}, applied by the security chains ({@code .cors(...)}).
 * Theja Admin ({@code /admin/v1/**}) also allows credentials (its refresh token is an HttpOnly
 * cookie), with the same explicit origins, plus the {@code X-Theja-Admin} header; everything else
 * keeps {@code allow-credentials} from the properties.
 */
@Configuration(proxyBeanMethods = false)
public class CorsConfig {

	@Bean
	CorsConfigurationSource corsConfigurationSource(CorsProperties properties) {
		CorsConfiguration cors = new CorsConfiguration();
		cors.setAllowedOrigins(properties.allowedOrigins());
		cors.setAllowedMethods(properties.allowedMethods());
		cors.setAllowedHeaders(properties.allowedHeaders());
		cors.setExposedHeaders(List.of(HttpHeaders.RETRY_AFTER));
		cors.setAllowCredentials(properties.allowCredentials());
		cors.setMaxAge(properties.maxAge());
		CorsConfiguration admin = new CorsConfiguration();
		admin.setAllowedOrigins(properties.allowedOrigins());
		admin.setAllowedMethods(properties.allowedMethods());
		admin.setAllowedHeaders(List.of(HttpHeaders.AUTHORIZATION, HttpHeaders.CONTENT_TYPE, "X-Theja-Admin"));
		admin.setExposedHeaders(List.of(HttpHeaders.RETRY_AFTER));
		admin.setAllowCredentials(true);
		admin.setMaxAge(properties.maxAge());
		UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
		// The more specific path first: the first matching pattern wins.
		source.registerCorsConfiguration("/admin/v1/**", admin);
		source.registerCorsConfiguration("/**", cors);
		return source;
	}

}
