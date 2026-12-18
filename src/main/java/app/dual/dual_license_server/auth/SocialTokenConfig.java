package app.dual.dual_license_server.auth;

import java.util.List;
import java.util.Set;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusReactiveJwtDecoder;

import app.dual.dual_license_server.admin.AdminProperties;

/**
 * Google and Apple ID-token verification against their published keys. Spring Security fetches
 * each JWKS with a non-blocking {@code WebClient} and caches it.
 */
@Configuration(proxyBeanMethods = false)
public class SocialTokenConfig {

	static final String GOOGLE_JWKS = "https://www.googleapis.com/oauth2/v3/certs";

	static final String APPLE_JWKS = "https://appleid.apple.com/auth/keys";

	static final Set<String> GOOGLE_ISSUERS = Set.of("accounts.google.com", "https://accounts.google.com");

	static final String APPLE_ISSUER = "https://appleid.apple.com";

	@Bean
	IdTokenDecoders idTokenDecoders(AuthProperties properties, AdminProperties admin) {
		NimbusReactiveJwtDecoder google = NimbusReactiveJwtDecoder.withJwkSetUri(GOOGLE_JWKS)
			.jwsAlgorithm(SignatureAlgorithm.RS256)
			.build();
		google.setJwtValidator(googleValidator(properties));
		NimbusReactiveJwtDecoder apple = NimbusReactiveJwtDecoder.withJwkSetUri(APPLE_JWKS)
			.jwsAlgorithm(SignatureAlgorithm.RS256)
			.build();
		apple.setJwtValidator(appleValidator(properties));
		NimbusReactiveJwtDecoder adminGoogle = NimbusReactiveJwtDecoder.withJwkSetUri(GOOGLE_JWKS)
			.jwsAlgorithm(SignatureAlgorithm.RS256)
			.build();
		adminGoogle.setJwtValidator(googleValidator(admin.googleClientIds()));
		return new IdTokenDecoders(google, apple, adminGoogle);
	}

	/** Google: issuer, one of our client ids as audience, and not expired. */
	public static OAuth2TokenValidator<Jwt> googleValidator(AuthProperties properties) {
		return googleValidator(properties.google().clientIds());
	}

	/** Google with the given client ids (the Theja Admin web client's). */
	public static OAuth2TokenValidator<Jwt> googleValidator(List<String> clientIds) {
		return new DelegatingOAuth2TokenValidator<>(new JwtTimestampValidator(),
				new JwtClaimValidator<String>(JwtClaimNames.ISS, GOOGLE_ISSUERS::contains), audienceIn(clientIds));
	}

	/** Apple: issuer, one of our audiences (bundle id or service id), and not expired. */
	public static OAuth2TokenValidator<Jwt> appleValidator(AuthProperties properties) {
		return new DelegatingOAuth2TokenValidator<>(new JwtTimestampValidator(),
				new JwtClaimValidator<String>(JwtClaimNames.ISS, APPLE_ISSUER::equals),
				audienceIn(properties.apple().audiences()));
	}

	private static OAuth2TokenValidator<Jwt> audienceIn(List<String> allowed) {
		return new JwtClaimValidator<List<String>>(JwtClaimNames.AUD,
				aud -> aud != null && aud.stream().anyMatch(allowed::contains));
	}

}
