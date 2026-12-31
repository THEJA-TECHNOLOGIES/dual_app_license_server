package app.dual.dual_license_server.auth;

import java.time.Duration;

/**
 * Separate per-IP budgets per hour for the public sign-in endpoints, loose enough for carrier
 * NAT (many phones behind one address), the per-device budgets for licenses and site failure
 * reports, the per-user budget for linked-account writes, the per-Business budget for audit exports
 * and the Theja Admin budgets (sign-in per IP, identifier reveals per staff member). Code sends are limited in {@link EmailCodeService}.
 */
public enum SignInBudget {

	CODE_CHECK("verify-ip:", 200), GOOGLE("google-ip:", 200), APPLE("apple-ip:", 200),
	SOCIAL_SIGN_UP("sign-up-ip:", 30), COMPLETE("complete-ip:", 30), LICENSE("license-device:", 60),
	LINKED_ACCOUNT_WRITE("linked-account-user:", 600), SITE_FAILURE_REPORT("site-failure-device:", 100),
	AUDIT_EXPORT("audit-export-business:", 10), ADMIN_CODE_CHECK("admin-verify-ip:", 200), ADMIN_TOTP("admin-totp-ip:", 60),
	ADMIN_REFRESH("admin-refresh-ip:", 200), ADMIN_REVEAL("admin-reveal-staff:", 20),
	/** Per user: links from the app to the website's Manage subscription page. */
	WEB_HANDOFF("web-handoff-user:", 30),
	/** Wrong codes for the store review account, see {@link ReviewAccountCodes}. */
	REVIEW_CODE_WRONG("review-code-ip:", 5);

	public static final Duration WINDOW = Duration.ofHours(1);

	public final String keyPrefix;

	public final int perHour;

	SignInBudget(String keyPrefix, int perHour) {
		this.keyPrefix = keyPrefix;
		this.perHour = perHour;
	}

}
