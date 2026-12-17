package app.dual.dual_license_server.common.security;

import org.springframework.boot.health.actuate.endpoint.HealthEndpoint;
import org.springframework.boot.security.autoconfigure.actuate.web.reactive.EndpointRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusReactiveJwtDecoder;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.ServerAuthenticationEntryPoint;
import org.springframework.security.web.server.authorization.ServerAccessDeniedHandler;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.device.DeviceRepository;
import app.dual.dual_license_server.user.User;
import app.dual.dual_license_server.user.UserRepository;

import java.util.Objects;

/**
 * {@code /v1/auth/**} (except logout), health and (when enabled) the API docs are public; every other request needs a valid ES256 access
 * token (our key, our issuer, unexpired) whose device is still active. Refusals are RFC 9457
 * problem details. Stateless: no sessions, Basic, form login or CSRF.
 */
@Configuration(proxyBeanMethods = false)
@EnableWebFluxSecurity
public class SecurityConfig {

	static final String[] DOCS_PATHS = { "/v3/api-docs", "/v3/api-docs/**", "/v3/api-docs.yaml", "/swagger-ui.html",
			"/swagger-ui/**", "/webjars/swagger-ui/**" };

	@Bean
	SecurityWebFilterChain securityWebFilterChain(ServerHttpSecurity http, ReactiveJwtDecoder accessTokenDecoder,
			@Value("${springdoc.api-docs.enabled:true}") boolean docsEnabled) {
		ServerAuthenticationEntryPoint unauthorized = (exchange, _) -> ProblemResponses.write(exchange.getResponse(),
				HttpStatus.UNAUTHORIZED, "Authentication is required.");
		ServerAccessDeniedHandler forbidden = (exchange, _) -> ProblemResponses.write(exchange.getResponse(),
				HttpStatus.FORBIDDEN, "Access is denied.");
		return http.csrf(ServerHttpSecurity.CsrfSpec::disable)
			.httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)
			.formLogin(ServerHttpSecurity.FormLoginSpec::disable)
			.logout(ServerHttpSecurity.LogoutSpec::disable)
			.authorizeExchange(exchanges -> {
				exchanges.matchers(EndpointRequest.to(HealthEndpoint.class)).permitAll();
				if (docsEnabled) {
					// Only when springdoc serves them: under prod these paths stay protected (401).
					exchanges.pathMatchers(DOCS_PATHS).permitAll();
				}
				exchanges.pathMatchers(HttpMethod.POST, "/v1/auth/logout")
					.authenticated()
					.pathMatchers("/v1/auth/**")
					.permitAll()
					.anyExchange()
					.authenticated();
			})
			.oauth2ResourceServer(oauth2 -> oauth2
				.jwt(jwt -> jwt.jwtDecoder(accessTokenDecoder)
					.jwtAuthenticationConverter(token -> Mono.just(new DeviceAuthenticationToken(token))))
				.authenticationEntryPoint(unauthorized)
				.accessDeniedHandler(forbidden))
			.exceptionHandling(handling -> handling.authenticationEntryPoint(unauthorized).accessDeniedHandler(forbidden))
			.build();
	}

	/**
	 * Verifies our access tokens, then rejects tokens whose device was removed or is unknown,
	 * or whose user is disabled or gone.
	 */
	@Bean
	ReactiveJwtDecoder accessTokenDecoder(SigningKeys keys, JwtProperties properties, DeviceRepository devices,
			UserRepository users) {
		NimbusReactiveJwtDecoder signatureAndClaims = NimbusReactiveJwtDecoder
			.withJwkSource(_ -> Flux.just(keys.publicJwk()))
			.jwsAlgorithm(SignatureAlgorithm.ES256)
			.build();
		signatureAndClaims.setJwtValidator(JwtValidators.createDefaultWithIssuer(properties.issuer()));
		return token -> signatureAndClaims.decode(token)
			.flatMap(jwt -> devices.findById(String.valueOf(jwt.getClaimAsString("did")))
				.filter(device -> device.isActive() && device.userId().equals(jwt.getSubject()))
				.flatMap(_ -> users.findById(Objects.requireNonNull(jwt.getSubject())))
				.filter(User::isActive)
				.map(_ -> jwt)
				.switchIfEmpty(Mono.error(() -> new BadJwtException("Device or account is not active"))));
	}

}
