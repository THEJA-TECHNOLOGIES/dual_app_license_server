package app.dual.dual_license_server.admin;

import java.time.Clock;
import java.util.List;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtTypeValidator;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusReactiveJwtDecoder;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.ServerAuthenticationEntryPoint;
import org.springframework.security.web.server.authorization.ServerAccessDeniedHandler;
import org.springframework.security.web.server.util.matcher.ServerWebExchangeMatchers;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.common.exception.ErrorCode;
import app.dual.dual_license_server.common.security.JwtProperties;
import app.dual.dual_license_server.common.security.ProblemResponses;
import app.dual.dual_license_server.common.security.SigningKeys;

/**
 * The {@code /admin/v1/**} filter chain, ahead of the {@code /v1} one: {@code /admin/v1/auth/**}
 * (but not its {@code step-up}) is open, everything else needs an admin access token ({@code aud admin}, our key and issuer,
 * unexpired) whose session is live and whose staff member is ACTIVE. User tokens ({@code aud app})
 * are refused here, as admin tokens are on {@code /v1}.
 */
@Configuration(proxyBeanMethods = false)
public class AdminSecurityConfig {

	@Bean
	@Order(Ordered.HIGHEST_PRECEDENCE)
	SecurityWebFilterChain adminSecurityWebFilterChain(ServerHttpSecurity http, SigningKeys keys, JwtProperties properties,
			StaffRepository staff, StaffSessionRepository sessions, Clock clock) {
		ServerAuthenticationEntryPoint unauthorized = (exchange, _) -> ProblemResponses.write(exchange.getResponse(),
				ErrorCode.UNAUTHORIZED);
		ServerAccessDeniedHandler forbidden = (exchange, _) -> ProblemResponses.write(exchange.getResponse(),
				ErrorCode.FORBIDDEN);
		return http.securityMatcher(ServerWebExchangeMatchers.pathMatchers("/admin/v1/**"))
			.csrf(ServerHttpSecurity.CsrfSpec::disable)
			.cors(Customizer.withDefaults())
			.httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)
			.formLogin(ServerHttpSecurity.FormLoginSpec::disable)
			.logout(ServerHttpSecurity.LogoutSpec::disable)
			.authorizeExchange(exchanges -> exchanges.pathMatchers("/admin/v1/auth/step-up/**").authenticated()
				.pathMatchers("/admin/v1/auth/**").permitAll().anyExchange().authenticated())
			.oauth2ResourceServer(oauth2 -> oauth2
				.jwt(jwt -> jwt.jwtDecoder(adminTokenDecoder(keys, properties, staff, sessions, clock))
					.jwtAuthenticationConverter(token -> Mono.just(new StaffAuthenticationToken(token))))
				.authenticationEntryPoint(unauthorized)
				.accessDeniedHandler(forbidden))
			.exceptionHandling(handling -> handling.authenticationEntryPoint(unauthorized).accessDeniedHandler(forbidden))
			.build();
	}

	/** Not a bean, so the {@code /v1} decoder stays the only {@link ReactiveJwtDecoder} bean. */
	static ReactiveJwtDecoder adminTokenDecoder(SigningKeys keys, JwtProperties properties, StaffRepository staff,
			StaffSessionRepository sessions, Clock clock) {
		NimbusReactiveJwtDecoder signatureAndClaims = NimbusReactiveJwtDecoder.withJwkSource(_ -> Flux.just(keys.publicJwk()))
			.jwsAlgorithm(SignatureAlgorithm.ES256)
			.build();
		signatureAndClaims.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
				JwtValidators.createDefaultWithIssuer(properties.issuer()), JwtTypeValidator.jwt(),
				new JwtClaimValidator<List<String>>(JwtClaimNames.AUD,
						aud -> aud != null && aud.contains(AdminTokenService.ADMIN_AUDIENCE))));
		return token -> signatureAndClaims.decode(token)
			.flatMap(jwt -> sessions.findById(String.valueOf(jwt.getClaimAsString("sid")))
				.filter(session -> session.revokedAt() == null && session.expiresAt().isAfter(clock.instant())
						&& session.staffId().equals(jwt.getSubject()))
				.flatMap(session -> staff.findById(session.staffId()))
				.filter(member -> member.status() == Staff.Status.ACTIVE)
				.map(_ -> jwt)
				.switchIfEmpty(Mono.error(() -> new BadJwtException("Staff session is not active"))));
	}

}
