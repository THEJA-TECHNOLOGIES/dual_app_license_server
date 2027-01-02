package app.dual.dual_license_server.common.security;

import java.util.List;
import java.util.Objects;
import java.util.Set;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.health.actuate.endpoint.HealthEndpoint;
import org.springframework.boot.security.autoconfigure.actuate.web.reactive.EndpointRequest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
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
import org.springframework.security.oauth2.server.resource.web.server.authentication.ServerBearerTokenAuthenticationConverter;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.ServerAuthenticationEntryPoint;
import org.springframework.security.web.server.authorization.ServerAccessDeniedHandler;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.business.MembershipService;
import app.dual.dual_license_server.common.exception.ApiException;
import app.dual.dual_license_server.common.exception.ErrorCode;
import app.dual.dual_license_server.device.DeviceRepository;
import app.dual.dual_license_server.user.User;
import app.dual.dual_license_server.user.UserRepository;

/**
 * Paths come from {@link SecurityProperties}: health and the public paths are open, docs paths
 * too while springdoc is enabled, and every other request needs a valid ES256 access token (our
 * key, our issuer, unexpired) whose device is still active and whose user is not disabled.
 * Refusals are RFC 9457 problem details. Stateless: no sessions, Basic, form login or CSRF.
 * CORS comes from {@link CorsConfig}.
 */
@Configuration(proxyBeanMethods = false)
@EnableWebFluxSecurity
public class SecurityConfig {

	private static final String REVENUECAT_WEBHOOK = "/v1/webhooks/revenuecat";

	/** Take the website's own session token, which {@code WebSubscriptionService} checks. */
	private static final Set<String> WEB_SESSION_PATHS = Set.of("/v1/web/subscription", "/v1/web/subscription/quote",
			"/v1/web/subscription/change", "/v1/web/subscription/payment", "/v1/web/subscription/cancel", "/v1/web/subscription/logout");

	private static final String LICENSES = "/v1/licenses";

	private static final ServerBearerTokenAuthenticationConverter BEARER = new ServerBearerTokenAuthenticationConverter();

	@Bean
	SecurityWebFilterChain securityWebFilterChain(ServerHttpSecurity http, ReactiveJwtDecoder accessTokenDecoder,
			SecurityProperties paths, @Value("${springdoc.api-docs.enabled:true}") boolean docsEnabled) {
		// A token refused with a reason (suspended member or Business) answers with that problem type.
		ServerAuthenticationEntryPoint unauthorized = (exchange, error) -> ProblemResponses.write(exchange.getResponse(),
				(error.getCause() instanceof ProblemJwtException refused && shown(refused.code(), exchange)) ? refused.code()
						: ErrorCode.UNAUTHORIZED);
		ServerAccessDeniedHandler forbidden = (exchange, _) -> ProblemResponses.write(exchange.getResponse(),
				ErrorCode.FORBIDDEN);
		return http.csrf(ServerHttpSecurity.CsrfSpec::disable)
			.cors(Customizer.withDefaults())
			.httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)
			.formLogin(ServerHttpSecurity.FormLoginSpec::disable)
			.logout(ServerHttpSecurity.LogoutSpec::disable)
			.authorizeExchange(exchanges -> {
				exchanges.matchers(EndpointRequest.to(HealthEndpoint.class)).permitAll();
				if (docsEnabled && !paths.docsPaths().isEmpty()) {
					// Only when springdoc serves them: under prod these paths stay protected (401).
					exchanges.pathMatchers(paths.docsPaths().toArray(String[]::new)).permitAll();
				}
				// Specific authenticated paths first, so they win over a broader public pattern.
				paths.authenticatedPaths()
					.forEach(path -> exchanges.pathMatchers(path.httpMethod(), path.pattern()).authenticated());
				if (!paths.publicPaths().isEmpty()) {
					exchanges.pathMatchers(paths.publicPaths().toArray(String[]::new)).permitAll();
				}
				exchanges.anyExchange().authenticated();
			})
			.oauth2ResourceServer(oauth2 -> oauth2
				// The RevenueCat webhook's Authorization header is its shared secret, not our token.
				.bearerTokenConverter(exchange -> (REVENUECAT_WEBHOOK.equals(exchange.getRequest().getPath().value())
						|| WEB_SESSION_PATHS.contains(exchange.getRequest().getPath().value())) ? Mono.empty() : BEARER.convert(exchange))
				.jwt(jwt -> jwt.jwtDecoder(accessTokenDecoder)
					.jwtAuthenticationConverter(token -> Mono.just(new DeviceAuthenticationToken(token))))
				.authenticationEntryPoint(unauthorized)
				.accessDeniedHandler(forbidden))
			.exceptionHandling(handling -> handling.authenticationEntryPoint(unauthorized).accessDeniedHandler(forbidden))
			.build();
	}

	/**
	 * Verifies our access tokens, then rejects tokens whose device was removed or is unknown,
	 * or whose user is disabled or gone, or whose Business or membership is suspended (403).
	 */
	@Bean
	ReactiveJwtDecoder accessTokenDecoder(SigningKeys keys, JwtProperties properties, DeviceRepository devices,
			UserRepository users, MembershipService memberships) {
		NimbusReactiveJwtDecoder signatureAndClaims = NimbusReactiveJwtDecoder
			.withJwkSource(_ -> Flux.just(keys.publicJwk()))
			.jwsAlgorithm(SignatureAlgorithm.ES256)
			.build();
		// typ must be JWT: a license (typ license+jwt) is signed with the same key but is not an access token.
		// aud must be app: a Theja Admin token (aud admin) is signed with the same key but is not for /v1.
		signatureAndClaims.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
				JwtValidators.createDefaultWithIssuer(properties.issuer()), JwtTypeValidator.jwt(),
				new JwtClaimValidator<List<String>>(JwtClaimNames.AUD,
						aud -> aud != null && aud.contains(TokenService.APP_AUDIENCE))));
		return token -> signatureAndClaims.decode(token)
			.flatMap(jwt -> devices.findById(String.valueOf(jwt.getClaimAsString("did")))
				.filter(device -> (device.isActive() || device.isRemoved()) && device.userId().equals(jwt.getSubject()))
				.flatMap(device -> users.findById(Objects.requireNonNull(jwt.getSubject()))
					.filter(User::isActive)
					.flatMap(user -> device.isRemoved() ? removed(memberships, user) : memberships.check(user)
						.onErrorMap(ApiException.class, error -> new ProblemJwtException(error.getCode()))))
				.map(_ -> jwt)
				.switchIfEmpty(Mono.error(() -> new BadJwtException("Device or account is not active"))));
	}

	/** A removed device of a user in good standing; a suspended one stays the generic 401 (refresh says why). */
	private static Mono<MembershipService.Access> removed(MembershipService memberships, User user) {
		return memberships.check(user)
			.onErrorComplete(ApiException.class)
			.flatMap(_ -> Mono.error(new ProblemJwtException(ErrorCode.DEVICE_REMOVED)));
	}

	/** {@code /problems/device-removed} is answered only by {@code POST /v1/licenses} (and refresh); elsewhere 401. */
	private static boolean shown(ErrorCode code, ServerWebExchange exchange) {
		return code != ErrorCode.DEVICE_REMOVED || LICENSES.equals(exchange.getRequest().getPath().value());
	}

}
