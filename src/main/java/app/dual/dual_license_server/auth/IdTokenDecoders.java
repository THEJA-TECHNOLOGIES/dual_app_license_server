package app.dual.dual_license_server.auth;

import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;

/**
 * Decoders for Google and Apple ID tokens (signature, issuer, audience, expiry). One bean, so
 * tests can replace it with decoders that trust a locally generated key.
 */
public record IdTokenDecoders(ReactiveJwtDecoder google, ReactiveJwtDecoder apple) {
}
