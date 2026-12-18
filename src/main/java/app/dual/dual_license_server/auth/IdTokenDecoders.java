package app.dual.dual_license_server.auth;

import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;

/**
 * Decoders for Google and Apple ID tokens (signature, issuer, audience, expiry), and for Google
 * tokens of the Theja Admin web client ({@code adminGoogle}, admin client ids). One bean, so tests
 * can replace it with decoders that trust a locally generated key.
 */
public record IdTokenDecoders(ReactiveJwtDecoder google, ReactiveJwtDecoder apple, ReactiveJwtDecoder adminGoogle) {
}
