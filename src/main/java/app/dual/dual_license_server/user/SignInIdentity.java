package app.dual.dual_license_server.user;

import app.dual.dual_license_server.user.Identity.Provider;

/**
 * A verified way of signing in, before it is matched to a user: an email proven by a code, or
 * a Google/Apple ID token. {@code email} is lower-case and may be null (Apple without the email
 * scope); {@code emailVerified} says whether it may be used to link to, or sign up, a user.
 * {@code name} is the provider's display name (Google's {@code name} claim), else null.
 * {@code clientId} is the audience of an Apple ID token, else null.
 */
public record SignInIdentity(Provider provider, String subject, String email, boolean emailVerified, String name,
		String clientId) {

	public SignInIdentity(Provider provider, String subject, String email, boolean emailVerified, String name) {
		this(provider, subject, email, emailVerified, name, null);
	}

	/** The email if verified, else null. */
	public String verifiedEmail() {
		return this.emailVerified ? this.email : null;
	}

}
