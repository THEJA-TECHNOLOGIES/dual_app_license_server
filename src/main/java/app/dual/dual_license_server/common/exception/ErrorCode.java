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
	INVALID_DELETION_TOKEN(HttpStatus.UNAUTHORIZED, "/problems/invalid-deletion-token", "Deletion expired",
			"This deletion can no longer be completed. Start again."),
	INVALID_HANDOFF(HttpStatus.UNAUTHORIZED, "/problems/invalid-handoff", "Link expired",
			"This link has expired or was already used. Sign in with your email."),
	WEB_SESSION_EXPIRED(HttpStatus.UNAUTHORIZED, "/problems/session-expired", "Session expired", "Sign in again."),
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
	PLAN_LIMIT_LOCKED(HttpStatus.CONFLICT, "/problems/plan-limit-locked", "Over the plan limit",
			"This is over your plan's limit. Upgrade, or delete or archive something to free a place."),
	LINKED_ACCOUNT_NOT_FOUND(HttpStatus.NOT_FOUND, "/problems/linked-account-not-found", "Linked account not found",
			"No such linked account on your account."),
	PERSONAL_ONLY(HttpStatus.FORBIDDEN, "/problems/personal-only", "Personal accounts only",
			"This is available to Personal accounts only."),

	// Business
	EMAIL_IN_USE(HttpStatus.CONFLICT, "/problems/email-in-use", "Email in use", "This email already has an account."),
	NOT_ENOUGH_SEATS(HttpStatus.CONFLICT, "/problems/not-enough-seats", "Not enough seats",
			"There are not enough free seats for these invites."),
	INVITE_NOT_FOUND(HttpStatus.NOT_FOUND, "/problems/invite-not-found", "Invite not found", "No such invite."),
	INVITE_EXPIRED(HttpStatus.GONE, "/problems/invite-expired", "Invite expired",
			"This invite has expired. Ask for a new one."),
	BUSINESS_SUSPENDED(HttpStatus.FORBIDDEN, "/problems/business-suspended", "Business suspended",
			"This Business is suspended."),
	BUSINESS_DELETED(HttpStatus.FORBIDDEN, "/problems/business-deleted", "Business deleted",
			"This Business has been deleted."),
	DELETION_ALREADY_REQUESTED(HttpStatus.CONFLICT, "/problems/deletion-already-requested", "Deletion already requested",
			"This Business's deletion has already been requested."),
	NO_DELETION_REQUEST(HttpStatus.CONFLICT, "/problems/no-deletion-request", "No deletion request",
			"This Business has no deletion request to cancel."),
	MEMBER_SUSPENDED(HttpStatus.FORBIDDEN, "/problems/member-suspended", "Member suspended",
			"Your access to this Business is suspended."),
	NOT_BUSINESS_ADMIN(HttpStatus.FORBIDDEN, "/problems/not-business-admin", "Not a Business admin",
			"The console is for Business owners, admins and billing members."),
	BUSINESS_ROLE_REQUIRED(HttpStatus.FORBIDDEN, "/problems/business-role-required", "Business role required",
			"Your Business role does not allow this."),
	MEMBER_NOT_FOUND(HttpStatus.NOT_FOUND, "/problems/member-not-found", "Member not found",
			"No such member in your Business."),
	OWNER_MUST_TRANSFER(HttpStatus.CONFLICT, "/problems/owner-must-transfer", "Transfer ownership first",
			"A Business Owner can't delete their account; transfer ownership first."),
	OWNER_CHANGE_NOT_ALLOWED(HttpStatus.CONFLICT, "/problems/owner-change-not-allowed", "Owner can't be changed",
			"The Owner can't be changed, suspended or removed. Transfer ownership first."),
	NO_LICENSE_FOR_WEB(HttpStatus.FORBIDDEN, "/problems/no-license-for-web", "No license for the console",
			"Licenses are for Dual App devices, not Business console sessions."),
	INVALID_TRANSFER_TARGET(HttpStatus.CONFLICT, "/problems/invalid-transfer-target", "Invalid new owner",
			"Ownership can only go to an active Admin or Billing member."),
	DEVICE_WIPED(HttpStatus.FORBIDDEN, "/problems/device-wiped", "Device wiped",
			"Your admin removed this device. Delete this Business's data on it."),
	DEVICE_REMOVED(HttpStatus.FORBIDDEN, "/problems/device-removed", "Device removed",
			"This device was removed from your account. Its accounts were erased."),
	CONSOLE_ONLY(HttpStatus.FORBIDDEN, "/problems/console-only", "Console only",
			"Billing members use the Business console, not Dual App."),
	NO_SEAT(HttpStatus.FORBIDDEN, "/problems/no-seat", "No Dual App seat",
			"Your role doesn't include a Dual App seat. Ask your Owner to give you a seat."),
	WORKSPACE_NOT_FOUND(HttpStatus.NOT_FOUND, "/problems/workspace-not-found", "Workspace not found",
			"No such workspace in your Business."),
	WORKSPACE_NAME_TAKEN(HttpStatus.CONFLICT, "/problems/workspace-name-taken", "Workspace name taken",
			"Another workspace of your Business already has this name."),
	RESTORE_WINDOW_PASSED(HttpStatus.CONFLICT, "/problems/restore-window-passed", "Too late to restore",
			"A workspace can be restored only within 30 days of archiving it."),
	INVALID_WORKSPACE_MEMBER(HttpStatus.CONFLICT, "/problems/invalid-workspace-member", "Invalid workspace member",
			"Workspace roles are only for active members of your Business who are not Billing members."),
	TYPE_NOT_ALLOWED(HttpStatus.CONFLICT, "/problems/type-not-allowed", "Type not allowed",
			"This workspace doesn't allow linked accounts of this type."),
	DUPLICATE_IDENTIFIER(HttpStatus.CONFLICT, "/problems/duplicate-identifier", "Duplicate identifier",
			"This workspace already has a linked account with this identifier."),

	// Theja Admin
	ADMIN_NOT_STAFF(HttpStatus.FORBIDDEN, "/problems/admin-not-staff", "Not staff", "This account has no access to Theja Admin."),
	CONSOLE_2FA_ENABLED(HttpStatus.CONFLICT, "/problems/console-2fa-enabled", "2-step sign-in is on",
			"Console 2-step sign-in is already on; disable it first."),
	INVALID_TOTP(HttpStatus.UNAUTHORIZED, "/problems/invalid-totp", "Invalid code", "The authenticator code is wrong."),
	TOTP_ENROLMENT_REQUIRED(HttpStatus.FORBIDDEN, "/problems/totp-enrolment-required", "Authenticator required",
			"Set up an authenticator app to sign in."),
	TOTP_REQUIRED(HttpStatus.CONFLICT, "/problems/totp-required", "Authenticator required",
			"Theja requires an authenticator app; replace it instead."),
	ADMIN_SESSION_EXPIRED(HttpStatus.UNAUTHORIZED, "/problems/admin-session-expired", "Session expired", "Sign in again."),
	ADMIN_COOKIE_REQUEST_REFUSED(HttpStatus.FORBIDDEN, "/problems/forbidden", "Forbidden",
			"This request must come from the Theja Admin site."),
	STEP_UP_REQUIRED(HttpStatus.UNAUTHORIZED, "/problems/step-up-required", "Code required",
			"Enter a current authenticator code, or the emailed code, to do this."),
	ADMIN_ROLE_REQUIRED(HttpStatus.FORBIDDEN, "/problems/admin-role-required", "Staff role required",
			"Your staff role does not allow this."),
	LAST_OWNER(HttpStatus.CONFLICT, "/problems/last-owner", "Last owner",
			"The last active Owner can't be demoted, disabled or removed."),
	SELF_CHANGE_NOT_ALLOWED(HttpStatus.CONFLICT, "/problems/self-change-not-allowed", "Can't change yourself",
			"Ask another Owner to change your own access."),
	STAFF_NOT_FOUND(HttpStatus.NOT_FOUND, "/problems/staff-not-found", "Staff not found", "No such staff member."),
	USER_NOT_FOUND(HttpStatus.NOT_FOUND, "/problems/user-not-found", "User not found", "No such user."),
	BUSINESS_NOT_FOUND(HttpStatus.NOT_FOUND, "/problems/business-not-found", "Business not found", "No such Business."),
	PLAN_NOT_FOUND(HttpStatus.NOT_FOUND, "/problems/plan-not-found", "Plan not found", "No such plan."),
	PRICE_NOT_FOUND(HttpStatus.NOT_FOUND, "/problems/price-not-found", "Price not found", "No such price."),
	NO_PRICE(HttpStatus.NOT_FOUND, "/problems/no-price", "No price", "This plan has no price for this region and period."),
	NO_SUBSCRIPTION(HttpStatus.NOT_FOUND, "/problems/no-subscription", "No subscription", "There is no subscription to change."),
	ALREADY_SUBSCRIBED(HttpStatus.CONFLICT, "/problems/already-subscribed", "Already subscribed",
			"There is already an active subscription."),
	SUBSCRIPTION_NOT_ACTIVE(HttpStatus.CONFLICT, "/problems/subscription-not-active", "Subscription not active",
			"This subscription has ended or was stopped. Start a new one."),
	CHANGE_PENDING(HttpStatus.CONFLICT, "/problems/change-pending", "Plan already changed",
			"You already changed your plan in this paid period. You can change it again after the next renewal."),
	REFUND_ALREADY_USED(HttpStatus.CONFLICT, "/problems/refund-already-used", "Refund already used",
			"You already had your one automatic refund. You can still cancel without one."),
	REFUND_NOT_AVAILABLE(HttpStatus.CONFLICT, "/problems/refund-not-available", "No refund",
			"A refund is possible only within 7 days of your first payment. You can still cancel without one."),
	STORE_SUBSCRIPTION_ACTIVE(HttpStatus.CONFLICT, "/problems/store-subscription-active", "Store subscription active",
			"You already pay through the App Store or Google Play. Manage that subscription in the store."),
	INVALID_PAYMENT_SIGNATURE(HttpStatus.BAD_REQUEST, "/problems/invalid-payment-signature", "Invalid payment signature",
			"The payment could not be verified."),
	PAYMENT_PROVIDER_ERROR(HttpStatus.BAD_GATEWAY, "/problems/payment-provider-error", "Payment provider error",
			"The payment provider refused the request."),
	PAYMENT_NOT_FOUND(HttpStatus.NOT_FOUND, "/problems/payment-not-found", "Payment not found", "No such payment."),
	PAYMENT_NOT_REFUNDABLE(HttpStatus.CONFLICT, "/problems/payment-not-refundable", "Payment not refundable",
			"Only a captured payment can be refunded."),
	STORE_REFUND_ONLY(HttpStatus.CONFLICT, "/problems/store-refund-only", "Refund in the store",
			"App Store and Google Play payments are refunded in the store."),
	BILLING_EVENT_NOT_FOUND(HttpStatus.NOT_FOUND, "/problems/billing-event-not-found", "Event not found", "No such billing event."),
	BILLING_EVENT_PROCESSED(HttpStatus.CONFLICT, "/problems/billing-event-processed", "Event already processed",
			"This event was already processed."),
	EMAIL_IS_PERSONAL(HttpStatus.CONFLICT, "/problems/email-is-personal", "Personal account",
			"This email has a Personal account, so it can't own a Business."),
	OWNER_ALREADY_JOINED(HttpStatus.CONFLICT, "/problems/owner-already-joined", "Owner already joined",
			"The Owner has already joined; there is no invite to resend."),
	OWNER_NOT_JOINED(HttpStatus.CONFLICT, "/problems/owner-not-joined", "Owner not joined",
			"The Owner hasn't joined yet; resend the Owner invite to a new email instead."),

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
