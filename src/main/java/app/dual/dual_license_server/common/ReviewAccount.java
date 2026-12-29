package app.dual.dual_license_server.common;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The accounts App Store and Play reviewers sign in with ({@code app.review-account.*}): one or more
 * emails, separated by commas, that share one {@code code}. The code always works for app sign-in,
 * so no email is needed. Off unless both are set. The code is a secret: it comes only from the
 * environment and is never logged.
 */
@ConfigurationProperties("app.review-account")
public record ReviewAccount(String email, String code) {

	private static final Pattern EMAIL = Pattern.compile("[^@\\s]+@[^@\\s]+\\.[^@\\s]+");

	private static final Pattern CODE = Pattern.compile("[0-9]{6}");

	public ReviewAccount {
		email = (email == null) ? "" : email.trim().toLowerCase(Locale.ROOT);
		code = (code == null) ? "" : code.trim();
	}

	/**
	 * Fails startup on a wrong setting. Not done in the constructor: a binding error would print the
	 * value, and the code must never be shown.
	 */
	public void requireValid() {
		if (!this.code.isEmpty() && !CODE.matcher(this.code).matches()) {
			throw new IllegalStateException("APP_REVIEW_ACCOUNT_CODE (app.review-account.code) must be exactly 6 digits");
		}
		if (!emails().stream().allMatch(one -> EMAIL.matcher(one).matches())) {
			throw new IllegalStateException(
					"APP_REVIEW_ACCOUNT_EMAIL (app.review-account.email) must be email addresses separated by commas");
		}
	}

	/** True only when both settings are present and this (normalized) email is one of the review emails. */
	public boolean is(String normalizedEmail) {
		return !this.code.isEmpty() && emails().contains(normalizedEmail);
	}

	private List<String> emails() {
		return Arrays.stream(this.email.split(",")).map(String::trim).filter(one -> !one.isEmpty()).toList();
	}

	@Override
	public String toString() {
		return "ReviewAccount[]";
	}

}
