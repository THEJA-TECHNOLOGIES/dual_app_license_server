package app.dual.dual_license_server.notification;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import reactor.core.publisher.Mono;

import app.dual.dual_license_server.admin.StaffRole;
import app.dual.dual_license_server.business.BusinessRole;
import app.dual.dual_license_server.device.Device.Platform;

/** Test sender: remembers what would have been emailed instead of sending it. */
public final class CapturingEmailSender implements EmailSender {

	private final Map<String, String> lastCode = new ConcurrentHashMap<>();

	private final Map<String, String> stepUpCodes = new ConcurrentHashMap<>();

	private final Map<String, String> businessDeletionCodes = new ConcurrentHashMap<>();

	private final Map<String, Integer> sent = new ConcurrentHashMap<>();

	private final List<String> welcomed = new CopyOnWriteArrayList<>();

	private final List<String> deviceAlerts = new CopyOnWriteArrayList<>();

	private final Set<String> failing = ConcurrentHashMap.newKeySet();

	private final Map<String, String> lastInviteToken = new ConcurrentHashMap<>();

	private final Map<String, String> staffInvites = new ConcurrentHashMap<>();

	private final List<String> deletionRequests = new CopyOnWriteArrayList<>();

	private final List<String> signedOut = new CopyOnWriteArrayList<>();

	private final List<String> deleted = new CopyOnWriteArrayList<>();

	private final List<String> billingEmails = new CopyOnWriteArrayList<>();

	/** Makes sending a code to {@code email} fail, as an unreachable provider would. */
	public void failFor(String email) {
		this.failing.add(email);
	}

	@Override
	public Mono<Void> sendSignInCode(String email, String code) {
		if (this.failing.contains(email)) {
			return Mono.error(new IllegalStateException("provider down"));
		}
		return Mono.fromRunnable(() -> {
			this.lastCode.put(email, code);
			this.sent.merge(email, 1, Integer::sum);
		});
	}

	@Override
	public Mono<Void> sendWelcome(String email, String displayName) {
		return Mono.fromRunnable(() -> this.welcomed.add(email));
	}

	@Override
	public Mono<Void> sendNewDeviceAlert(String email, String displayName, Platform platform, String model, long devicesUsed,
			int maxDevices, Instant signedInAt) {
		return Mono.fromRunnable(() -> this.deviceAlerts.add(email));
	}

	@Override
	public Mono<Void> sendBusinessInvite(String email, String businessName, String inviterName, BusinessRole role,
			List<String> workspaceNames, String token, Instant expiresAt) {
		return Mono.fromRunnable(() -> this.lastInviteToken.put(email, token));
	}

	@Override
	public Mono<Void> sendOwnerInvite(String email, String ownerName, String businessName, String planCode, int seats, String token,
			Instant expiresAt) {
		return Mono.fromRunnable(() -> this.lastInviteToken.put(email, token));
	}

	@Override
	public Mono<Void> sendSignedOutForSafety(String email, String displayName, Platform platform, String model, Instant revokedAt) {
		return Mono.fromRunnable(() -> this.signedOut.add(email));
	}

	@Override
	public Mono<Void> sendAccountDeleted(String email, String displayName, Instant deletedAt, boolean storeSubscriptionActive) {
		return Mono.fromRunnable(() -> this.deleted.add(email));
	}

	public long signedOutCount(String email) {
		return this.signedOut.stream().filter(email::equals).count();
	}

	public long accountDeletedCount(String email) {
		return this.deleted.stream().filter(email::equals).count();
	}

	public String lastInviteToken(String email) {
		return this.lastInviteToken.get(email);
	}

	public String lastCode(String email) {
		return this.lastCode.get(email);
	}

	public int sentCount(String email) {
		return this.sent.getOrDefault(email, 0);
	}

	public long welcomeCount(String email) {
		return this.welcomed.stream().filter(email::equals).count();
	}

	public long deviceAlertCount(String email) {
		return this.deviceAlerts.stream().filter(email::equals).count();
	}

	@Override
	public Mono<Void> sendDeletionRequest(String to, String businessName, String businessId, String reason, Instant requestedAt) {
		return Mono.fromRunnable(() -> this.deletionRequests.add(to + " " + businessId));
	}

	@Override
	public Mono<Void> sendDeletionCancelled(String to, String businessName, String businessId, Instant cancelledAt) {
		return billing(to, "deletion-cancelled " + businessId);
	}

	@Override
	public Mono<Void> sendBusinessDeletionCode(String email, String businessName, String code) {
		return this.failing.contains(email) ? Mono.error(new IllegalStateException("provider down"))
				: Mono.fromRunnable(() -> this.businessDeletionCodes.put(email, code));
	}

	/** The last Business deletion code emailed to {@code email}, or null. */
	public String businessDeletionCode(String email) {
		return this.businessDeletionCodes.get(email);
	}

	/** "{@code to} {@code businessId}" for each deletion request sent to support. */
	public List<String> deletionRequests() {
		return this.deletionRequests;
	}

	@Override
	public Mono<Void> sendStaffInvite(String email, String name, StaffRole role, String inviterName, String consoleUrl) {
		return Mono.fromRunnable(() -> this.staffInvites.put(email, consoleUrl));
	}

	@Override
	public Mono<Void> sendPlanActivated(String email, String displayName, String planName, Long amount, String currency,
			String billedVia, boolean yearly, int maxAccounts, int maxDevices, Instant renewsAt, String manageUrl) {
		return billing(email, "plan-activated");
	}

	@Override
	public Mono<Void> sendComplimentaryGranted(String email, String displayName, String planName, String accessType,
			Instant validUntil, int maxAccounts, int maxDevices) {
		return billing(email, "complimentary-granted");
	}

	@Override
	public Mono<Void> sendPlanChanged(String email, String displayName, String oldPlanName, int oldMaxAccounts, String newPlanName,
			int maxAccounts, int maxDevices, Long amount, String currency, String billedVia, boolean yearly, Instant renewsAt) {
		return billing(email, "plan-changed");
	}

	@Override
	public Mono<Void> sendStoreBillingIssue(String email, String displayName, String planName, String storeName, Instant graceEndsAt,
			String storeManageUrl) {
		return billing(email, "store-billing-issue");
	}

	@Override
	public Mono<Void> sendPaymentReceipt(String email, String displayName, String planName, boolean yearly, long amount,
			String currency, Instant paidAt, Instant periodStart, Instant periodEnd, String paymentMethod, String receiptNumber,
			String manageUrl) {
		return billing(email, "payment-receipt");
	}

	@Override
	public Mono<Void> sendPaymentFailed(String email, String displayName, String planName, long amount, String currency,
			Instant nextChargeAt, boolean halted, String manageUrl) {
		return billing(email, "payment-failed");
	}

	@Override
	public Mono<Void> sendSubscriptionCancelled(String email, String displayName, String planName, Instant endsAt,
			String manageUrl) {
		return billing(email, "subscription-cancelled");
	}

	@Override
	public Mono<Void> sendBackToFree(String email, String displayName, String oldPlanName, Long lockedCount,
			String freeAccounts, int freeDevices) {
		return billing(email, "back-to-free");
	}

	@Override
	public Mono<Void> sendRefundProcessed(String email, String displayName, long amount, String currency, String paymentMethod,
			String refundId, String receiptNumber, Instant refundedAt, String currentPlanName) {
		return billing(email, "refund-processed");
	}

	@Override
	public Mono<Void> sendRefundRequest(String to, String businessName, String businessId, String requester, long amount,
			String currency, Instant paidAt, String razorpayPaymentId, String razorpayInvoiceId, String reason) {
		return billing(to, "refund-request " + razorpayPaymentId);
	}

	@Override
	public Mono<Void> sendStaffStepUpCode(String email, String name, String code) {
		return this.failing.contains(email) ? Mono.error(new IllegalStateException("provider down"))
				: Mono.fromRunnable(() -> this.stepUpCodes.put(email, code));
	}

	@Override
	public Mono<Void> sendStaffTotpReset(String email, String name, String resetBy, Instant resetAt) {
		return billing(email, "staff-totp-reset");
	}

	/** The last Theja Admin step-up code emailed to {@code email}, or null. */
	public String stepUpCode(String email) {
		return this.stepUpCodes.get(email);
	}

	private Mono<Void> billing(String email, String template) {
		return Mono.fromRunnable(() -> this.billingEmails.add(email + " " + template));
	}

	/** Billing emails sent, as "{@code email} {@code template}". */
	public List<String> billingEmails() {
		return this.billingEmails;
	}

	/** The console URL in the last Theja Admin invite to {@code email}, or null. */
	public String staffInviteUrl(String email) {
		return this.staffInvites.get(email);
	}

}
