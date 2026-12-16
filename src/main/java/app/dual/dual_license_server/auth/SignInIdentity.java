package app.dual.dual_license_server.auth;

import app.dual.dual_license_server.user.Identity.Provider;

/**
 * Who proved their identity: the provider and its stable subject, plus a lower-case email
 * when one is known and verified ({@code email} is null otherwise).
 */
public record SignInIdentity(Provider provider, String subject, String email, boolean emailVerified) {
}
