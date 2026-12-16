package app.dual.dual_license_server.common;

import java.nio.charset.StandardCharsets;

import org.springframework.boot.health.actuate.endpoint.HealthEndpoint;
import org.springframework.boot.security.autoconfigure.actuate.web.reactive.EndpointRequest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.web.server.SecurityWebFilterChain;
import reactor.core.publisher.Mono;

/**
 * Phase 1 baseline: health is open, everything else is refused with an RFC 9457 problem
 * detail. Phase 2 replaces the deny rule with access-token (JWT) authentication.
 */
@Configuration(proxyBeanMethods = false)
@EnableWebFluxSecurity
public class SecurityConfig {

	@Bean
	SecurityWebFilterChain securityWebFilterChain(ServerHttpSecurity http) {
		return http
			.csrf(ServerHttpSecurity.CsrfSpec::disable)
			.httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)
			.formLogin(ServerHttpSecurity.FormLoginSpec::disable)
			.logout(ServerHttpSecurity.LogoutSpec::disable)
			.authorizeExchange(exchanges -> exchanges
				.matchers(EndpointRequest.to(HealthEndpoint.class)).permitAll()
				.anyExchange().denyAll())
			.exceptionHandling(handling -> handling
				.authenticationEntryPoint((exchange, ex) ->
					writeProblem(exchange.getResponse(), HttpStatus.UNAUTHORIZED, "Authentication is required."))
				.accessDeniedHandler((exchange, ex) ->
					writeProblem(exchange.getResponse(), HttpStatus.FORBIDDEN, "Access is denied.")))
			.build();
	}

	private static Mono<Void> writeProblem(ServerHttpResponse response, HttpStatus status, String detail) {
		// Static, fixed text only, so plain string formatting needs no JSON escaping.
		String body = """
				{"type":"about:blank","title":"%s","status":%d,"detail":"%s"}"""
			.formatted(status.getReasonPhrase(), status.value(), detail);
		response.setStatusCode(status);
		response.getHeaders().setContentType(MediaType.APPLICATION_PROBLEM_JSON);
		return response.writeWith(Mono.just(response.bufferFactory().wrap(body.getBytes(StandardCharsets.UTF_8))));
	}

}
