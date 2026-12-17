package app.dual.dual_license_server.auth;

import java.time.Duration;

/**
 * Separate per-IP budgets per hour for the public sign-in endpoints, loose enough for carrier
 * NAT (many phones behind one address). Code sends are limited in {@link EmailCodeService}.
 */
enum SignInBudget {

	CODE_CHECK("verify-ip:", 200), GOOGLE("google-ip:", 200), APPLE("apple-ip:", 200),
	SOCIAL_SIGN_UP("sign-up-ip:", 30), COMPLETE("complete-ip:", 30);

	static final Duration WINDOW = Duration.ofHours(1);

	final String keyPrefix;

	final int perHour;

	SignInBudget(String keyPrefix, int perHour) {
		this.keyPrefix = keyPrefix;
		this.perHour = perHour;
	}

}
