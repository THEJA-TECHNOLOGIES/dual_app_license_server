package app.dual.dual_license_server.auth;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.common.exception.ApiException;
import app.dual.dual_license_server.common.exception.ErrorCode;
import app.dual.dual_license_server.user.Identity.Provider;
import app.dual.dual_license_server.user.SignInIdentity;

/** Turns a Google or Apple ID token into a verified sign-in identity. */
@Slf4j
@Component
@RequiredArgsConstructor
public class SocialTokenVerifier {

	private final IdTokenDecoders decoders;

	private final AuthProperties properties;

	/** Google tokens must also carry {@code email_verified: true}. */
	public Mono<SignInIdentity> verifyGoogle(String idToken) {
		return decode(this.decoders.google(), idToken).flatMap(jwt -> {
			String email = jwt.getClaimAsString("email");
			if (email == null || !isTrue(jwt.getClaims().get("email_verified"))) {
				return Mono.error(invalidIdToken());
			}
			return Mono.just(new SignInIdentity(Provider.GOOGLE, jwt.getSubject(), EmailCodeService.normalize(email), true,
					jwt.getClaimAsString("name")));
		});
	}

	/** Apple sends the email only on the first sign-in (and may relay it); the {@code sub} is the key. */
	public Mono<SignInIdentity> verifyApple(String idToken) {
		return decode(this.decoders.apple(), idToken).map(jwt -> {
			String email = jwt.getClaimAsString("email");
			boolean verified = email != null && isTrue(jwt.getClaims().get("email_verified"));
			return new SignInIdentity(Provider.APPLE, jwt.getSubject(),
					verified ? EmailCodeService.normalize(email) : null, verified, null,
					jwt.getAudience().stream().filter(this.properties.apple().audiences()::contains).findFirst().orElse(null));
		});
	}

	private static Mono<Jwt> decode(ReactiveJwtDecoder decoder, String token) {
		return decoder.decode(token)
			.onErrorMap(JwtException.class, ex ->{
				log.error("Failed to decode IdToken",ex);
				return  invalidIdToken();
			})
			.filter(jwt -> jwt.getSubject() != null && !jwt.getSubject().isBlank())
			.switchIfEmpty(Mono.error(SocialTokenVerifier::invalidIdToken));
	}

	/** Google sends a boolean; Apple has sent both a boolean and the string "true". */
	private static boolean isTrue(Object claim) {
		return Boolean.TRUE.equals(claim) || "true".equals(claim);
	}

	static ApiException invalidIdToken() {
		return new ApiException(ErrorCode.INVALID_ID_TOKEN);
	}

}
