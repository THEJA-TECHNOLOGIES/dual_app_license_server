package app.dual.dual_license_server.notification;

import java.time.Instant;
import java.util.List;

import reactor.core.publisher.Mono;

import app.dual.dual_license_server.admin.StaffRole;
import app.dual.dual_license_server.business.BusinessRole;
import app.dual.dual_license_server.device.Device.Platform;

/**
 * Sends user emails: {@code SmtpEmailSender} when {@code spring.mail.host} is set, else
 * {@link LoggingEmailSender} (never under {@code prod}). Each method takes the values its
 * template needs. Implementations must not block.
 */
public interface EmailSender {

	Mono<Void> sendSignInCode(String email, String code);

	Mono<Void> sendWelcome(String email, String displayName);

	/** {@code maxDevices} is -1 when unlimited. */
	Mono<Void> sendNewDeviceAlert(String email, String displayName, Platform platform, String model, long devicesUsed, int maxDevices,
			Instant signedInAt);

	/** An invite to join a Business, with the link token (never log it in production senders). */
	Mono<Void> sendBusinessInvite(String email, String businessName, String inviterName, BusinessRole role,
			List<String> workspaceNames, String token, Instant expiresAt);

	/** The invite to set up a new Business as its Owner, with the link token. */
	Mono<Void> sendOwnerInvite(String email, String ownerName, String businessName, String planCode, int seats, String token,
			Instant expiresAt);

	/** A refresh-token reuse revoked the sessions of this device. */
	Mono<Void> sendSignedOutForSafety(String email, String displayName, Platform platform, String model, Instant revokedAt);

	/** Sent to the old address after the account was deleted. */
	default Mono<Void> sendAccountDeleted(String email, String displayName, Instant deletedAt) {
		return sendAccountDeleted(email, displayName, deletedAt, false);
	}

	/** As above; {@code storeSubscriptionActive} adds "cancel your subscription in the store". */
	Mono<Void> sendAccountDeleted(String email, String displayName, Instant deletedAt, boolean storeSubscriptionActive);

	/** To Theja support: the Owner of {@code businessName} ({@code businessId}) asked for its deletion. */
	Mono<Void> sendDeletionRequest(String to, String businessName, String businessId, String reason, Instant requestedAt);

	/** To Theja support: the Owner cancelled that request. */
	Mono<Void> sendDeletionCancelled(String to, String businessName, String businessId, Instant cancelledAt);

	/** The code an Owner confirms their Business deletion request with (10 minutes). */
	Mono<Void> sendBusinessDeletionCode(String email, String businessName, String code);

	/** "{@code inviterName} added you to Theja Admin as {@code role}, sign in at {@code consoleUrl}" to a new Theja staff member. */
	Mono<Void> sendStaffInvite(String email, String name, StaffRole role, String inviterName, String consoleUrl);

	/**
	 * Billing emails. Amounts are in minor units of {@code currency} (the total, per-seat price
	 * times seats for a Business; null for a store subscription, shown "via {@code billedVia}");
	 * limits of -1 mean unlimited; {@code manageUrl} is where the
	 * subscription is managed (the pricing page for Personal, the console billing page for Business).
	 */
	Mono<Void> sendPlanActivated(String email, String displayName, String planName, Long amount, String currency, String billedVia,
			boolean yearly, int maxAccounts, int maxDevices, Instant renewsAt, String manageUrl);

	Mono<Void> sendComplimentaryGranted(String email, String displayName, String planName, String accessType, Instant validUntil,
			int maxAccounts, int maxDevices);

	/**
	 * The plan changed from {@code oldPlanName} to {@code newPlanName}. {@code amount} is null for a
	 * store subscription (the price shows "via {@code billedVia}").
	 */
	Mono<Void> sendPlanChanged(String email, String displayName, String oldPlanName, int oldMaxAccounts, String newPlanName,
			int maxAccounts, int maxDevices, Long amount, String currency, String billedVia, boolean yearly, Instant renewsAt);

	/** The App Store or Google Play couldn't renew; the plan stays until {@code graceEndsAt} ("-" when unknown). */
	Mono<Void> sendStoreBillingIssue(String email, String displayName, String planName, String storeName, Instant graceEndsAt,
			String storeManageUrl);

	/**
	 * A charge went through; {@code receiptNumber} is the Razorpay invoice (else payment) id,
	 * {@code paymentMethod} Razorpay's method (card, upi...) or null.
	 */
	Mono<Void> sendPaymentReceipt(String email, String displayName, String planName, boolean yearly, long amount, String currency,
			Instant paidAt, Instant periodStart, Instant periodEnd, String paymentMethod, String receiptNumber, String manageUrl);

	/**
	 * A charge failed; {@code nextChargeAt} is Razorpay's next attempt, or null when unknown;
	 * {@code halted} when Razorpay stopped retrying (the plan is paused).
	 */
	Mono<Void> sendPaymentFailed(String email, String displayName, String planName, long amount, String currency,
			Instant nextChargeAt, boolean halted, String manageUrl);

	/** Cancelled at the end of the paid period; the plan stays until {@code endsAt}. */
	Mono<Void> sendSubscriptionCancelled(String email, String displayName, String planName, Instant endsAt, String manageUrl);

	/**
	 * The paid plan ended; {@code lockedCount} linked accounts are over the free limit, null for a
	 * Business (no such line); {@code freeAccounts} and {@code freeDevices} are the free plan's
	 * limits as shown (e.g. "2 accounts", "1"; -1 devices shows Unlimited).
	 */
	Mono<Void> sendBackToFree(String email, String displayName, String oldPlanName, Long lockedCount, String freeAccounts,
			int freeDevices);

	/** Razorpay finished a refund of {@code amount}; {@code paymentMethod} as in the receipt. */
	Mono<Void> sendRefundProcessed(String email, String displayName, long amount, String currency, String paymentMethod,
			String refundId, String receiptNumber, Instant refundedAt, String currentPlanName);

	/** To Theja support: {@code requester} of a Business asked for a refund of this payment. */
	Mono<Void> sendRefundRequest(String to, String businessName, String businessId, String requester, long amount, String currency,
			Instant paidAt, String razorpayPaymentId, String razorpayInvoiceId, String reason);

	/** The code Theja staff without an authenticator confirm sensitive actions with (10 minutes). */
	Mono<Void> sendStaffStepUpCode(String email, String name, String code);

	/** An Owner ({@code resetBy}) removed a staff member's authenticator and ended their sessions. */
	Mono<Void> sendStaffTotpReset(String email, String name, String resetBy, Instant resetAt);

}
