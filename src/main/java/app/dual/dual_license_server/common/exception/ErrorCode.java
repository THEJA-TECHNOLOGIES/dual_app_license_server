package app.dual.dual_license_server.common.exception;

import java.net.URI;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

/**
 * Every error the API returns: HTTP status, RFC 9457 {@code type}, title and default detail.
 * Details are fixed text, never request data. Generic HTTP errors use {@code about:blank}.
 */
@Getter
@RequiredArgsConstructor
public enum ErrorCode {

	// Sign-in and accounts
	ACCOUNT_NOT_FOUND(HttpStatus.NOT_FOUND, "/problems/account-not-found", "No account",
			"No account uses this email. Create an account instead."),
	ACCOUNT_EXISTS(HttpStatus.CONFLICT, "/problems/account-exists", "Account exists",
			"An account already uses this email. Sign in instead."),
	ACCOUNT_DISABLED(HttpStatus.FORBIDDEN, "/problems/account-disabled", "Account disabled", "This account is disabled."),
	EMAIL_REQUIRED(HttpStatus.UNPROCESSABLE_CONTENT, "/problems/email-required", "Email required",
			"An email address is needed to create an account. Allow sharing your email and try again."),
	INVALID_CODE(HttpStatus.UNAUTHORIZED, "/problems/invalid-code", "Invalid code", "The code is wrong or no longer valid."),
	CODE_EXPIRED(HttpStatus.UNAUTHORIZED, "/problems/code-expired", "Code expired", "The code has expired. Request a new one."),
	TOO_MANY_ATTEMPTS(HttpStatus.TOO_MANY_REQUESTS, "/problems/too-many-attempts", "Too many attempts",
			"Too many wrong codes. Request a new one."),
	INVALID_ID_TOKEN(HttpStatus.UNAUTHORIZED, "/problems/invalid-id-token", "Invalid ID token",
			"The sign-in token could not be verified."),
	INVALID_SIGN_UP_TOKEN(HttpStatus.UNAUTHORIZED, "/problems/invalid-sign-up-token", "Sign-up expired",
			"This sign-up can no longer be completed. Start again."),
	INVALID_PENDING_SIGN_IN(HttpStatus.UNAUTHORIZED, "/problems/invalid-pending-sign-in", "Sign-in expired",
			"This sign-in can no longer be completed. Sign in again."),

	// Sessions
	INVALID_REFRESH_TOKEN(HttpStatus.UNAUTHORIZED, "/problems/invalid-refresh-token", "Invalid refresh token", "Sign in again."),
	TOKEN_REUSED(HttpStatus.UNAUTHORIZED, "/problems/token-reused", "Refresh token reused",
			"This session was ended for security. Sign in again."),

	// Devices
	DEVICE_LIMIT(HttpStatus.CONFLICT, "/problems/device-limit", "Device limit reached",
			"Your plan's device limit is reached. Remove a device to sign in here."),
	DEVICE_NOT_FOUND(HttpStatus.NOT_FOUND, "/problems/device-not-found", "Device not found", "No such device on your account."),

	// Linked accounts
	PLAN_LIMIT(HttpStatus.CONFLICT, "/problems/plan-limit", "Plan limit reached",
			"Your plan's linked-account limit is reached. Upgrade or remove one to add another."),
	LINKED_ACCOUNT_NOT_FOUND(HttpStatus.NOT_FOUND, "/problems/linked-account-not-found", "Linked account not found",
			"No such linked account on your account."),

	// Abuse protection
	EMAIL_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "/problems/email-unavailable", "Email unavailable",
			"The code could not be sent. Try again in a moment."),
	RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "/problems/rate-limited", "Too Many Requests", "Too many requests. Try again later."),

	// Generic HTTP errors
	BAD_REQUEST(HttpStatus.BAD_REQUEST, "about:blank", "Bad Request", "Invalid request content."),
	UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "about:blank", "Unauthorized", "Authentication is required."),
	FORBIDDEN(HttpStatus.FORBIDDEN, "about:blank", "Forbidden", "Access is denied."),
	INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "about:blank", "Internal Server Error", "An unexpected error occurred.");

	private final HttpStatus status;

	private final String type;

	private final String title;

	private final String detail;

	public URI typeUri() {
		return URI.create(this.type);
	}

}
