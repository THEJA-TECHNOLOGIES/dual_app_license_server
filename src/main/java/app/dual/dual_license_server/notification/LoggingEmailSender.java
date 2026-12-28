package app.dual.dual_license_server.notification;

import java.time.Instant;
import java.util.List;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.admin.StaffRole;
import app.dual.dual_license_server.business.BusinessRole;
import app.dual.dual_license_server.common.TestAccounts;
import app.dual.dual_license_server.device.Device.Platform;

/**
 * Development stand-in for a real email provider: logs at DEBUG so a developer can sign in
 * locally (enable with {@code LOGGING_LEVEL_APP_DUAL_DUAL_LICENSE_SERVER_NOTIFICATION=DEBUG}). Never active under {@code prod} or
 * {@code test}, so a deployed server never logs codes. Only when {@code spring.mail.host} is blank; otherwise
 * {@link SmtpEmailSender} sends. Under {@code local}, and for test addresses, invite links are logged at INFO
 * ({@code EmailCodeService} logs the codes under the same condition).
 */
@Slf4j
@Component
@Profile("!prod & !test")
@ConditionalOnExpression("'${spring.mail.host:}'.isBlank()")
@RequiredArgsConstructor
class LoggingEmailSender implements EmailSender {

	private final MailProperties properties;

	private final TestAccounts testAccounts;

	private final Environment environment;

	@Override
	public Mono<Void> sendSignInCode(String email, String code) {
		return Mono.fromRunnable(() -> log.debug("Sign-in code for {}: {}", mask(email), code));
	}

	@Override
	public Mono<Void> sendWelcome(String email, String displayName) {
		return Mono.fromRunnable(() -> log.debug("Welcome email for {}", mask(email)));
	}

	@Override
	public Mono<Void> sendNewDeviceAlert(String email, String displayName, Platform platform, String model, long devicesUsed,
			int maxDevices, Instant signedInAt) {
		return Mono.fromRunnable(() -> log.debug("New device email for {}: {} {}", mask(email), platform, model));
	}

	@Override
	public Mono<Void> sendBusinessInvite(String email, String businessName, String inviterName, BusinessRole role,
			List<String> workspaceNames, String token, Instant expiresAt) {
		return Mono.fromRunnable(() -> {
			log.debug("Business invite for {} to {} as {} (until {}): token {}", mask(email), businessName, role, expiresAt, token);
			// The same links as SmtpEmailSender: a Business role joins in the console, a member on the site.
			logInvite(email, (role != null) ? this.properties.consoleUrl() + "/invite/" + token
					: this.properties.siteUrl() + "/invite/?token=" + token);
		});
	}

	@Override
	public Mono<Void> sendOwnerInvite(String email, String ownerName, String businessName, String token, Instant expiresAt) {
		return Mono.fromRunnable(() -> {
			log.debug("Owner invite for {} to {} (until {}): token {}", mask(email), businessName, expiresAt, token);
			logInvite(email, this.properties.consoleUrl() + "/invite/" + token);
		});
	}

	@Override
	public Mono<Void> sendSignedOutForSafety(String email, String displayName, Platform platform, String model, Instant revokedAt) {
		return Mono.fromRunnable(() -> log.debug("Signed out for safety email for {}: {} {}", mask(email), platform, model));
	}

	@Override
	public Mono<Void> sendAccountDeleted(String email, String displayName, Instant deletedAt, boolean storeSubscriptionActive) {
		return Mono.fromRunnable(() -> log.debug("Account deleted email for {}", mask(email)));
	}

	@Override
	public Mono<Void> sendRefundProcessed(String email, String displayName, long amount, String currency, String paymentMethod,
			String refundId, String receiptNumber, Instant refundedAt, String currentPlanName) {
		return Mono.fromRunnable(() -> log.debug("Refund email for {}: {} {}", mask(email), amount, currency));
	}

	@Override
	public Mono<Void> sendRefundRequest(String to, String businessName, String businessId, String requester, long amount,
			String currency, Instant paidAt, String razorpayPaymentId, String razorpayInvoiceId, String reason) {
		return Mono.fromRunnable(() -> log.debug("Refund request for {} from Business {}", mask(to), businessId));
	}

	@Override
	public Mono<Void> sendStaffStepUpCode(String email, String name, String code) {
		return Mono.fromRunnable(() -> log.debug("Staff step-up code for {}: {}", mask(email), code));
	}

	@Override
	public Mono<Void> sendStaffTotpReset(String email, String name, String resetBy, Instant resetAt) {
		return Mono.fromRunnable(() -> log.debug("Staff authenticator reset email for {}", mask(email)));
	}

	private void logInvite(String email, String link) {
		if (this.environment.acceptsProfiles(Profiles.of("local")) || this.testAccounts.isTest(email)) {
			log.info("[INVITE] {} {}", email, link);
		}
	}

	static String mask(String email) {
		int at = email.indexOf('@');
		return (at <= 1) ? "***" + email.substring(Math.max(at, 0)) : email.charAt(0) + "***" + email.substring(at);
	}

	@Override
	public Mono<Void> sendDeletionRequest(String to, String businessName, String businessId, String reason, Instant requestedAt) {
		return Mono.fromRunnable(() -> log.debug("Business deletion request for {} sent to {}", businessId, mask(to)));
	}

	@Override
	public Mono<Void> sendDeletionCancelled(String to, String businessName, String businessId, Instant cancelledAt) {
		return Mono.fromRunnable(() -> log.debug("Business deletion cancelled for {} sent to {}", businessId, mask(to)));
	}

	@Override
	public Mono<Void> sendBusinessDeletionCode(String email, String businessName, String code) {
		return Mono.fromRunnable(() -> log.debug("Business deletion code for {}: {}", mask(email), code));
	}

	@Override
	public Mono<Void> sendStaffInvite(String email, String name, StaffRole role, String inviterName, String consoleUrl) {
		return Mono.fromRunnable(() -> {
			log.debug("Theja Admin invite for {}: sign in with this email at {}", mask(email), consoleUrl);
			logInvite(email, consoleUrl);
		});
	}

	@Override
	public Mono<Void> sendPlanActivated(String email, String displayName, String planName, Long amount, String currency,
			String billedVia, boolean yearly, int maxAccounts, int maxDevices, Instant renewsAt, String manageUrl) {
		return Mono.fromRunnable(() -> log.debug("Plan activated for {}: {}", mask(email), planName));
	}

	@Override
	public Mono<Void> sendComplimentaryGranted(String email, String displayName, String planName, String accessType,
			Instant validUntil, int maxAccounts, int maxDevices) {
		return Mono.fromRunnable(() -> log.debug("Complimentary {} ({}) granted for {}", planName, accessType, mask(email)));
	}

	@Override
	public Mono<Void> sendPlanChanged(String email, String displayName, String oldPlanName, int oldMaxAccounts, String newPlanName,
			int maxAccounts, int maxDevices, Long amount, String currency, String billedVia, boolean yearly, Instant renewsAt) {
		return Mono.fromRunnable(() -> log.debug("Plan changed for {}: {} to {}", mask(email), oldPlanName, newPlanName));
	}

	@Override
	public Mono<Void> sendStoreBillingIssue(String email, String displayName, String planName, String storeName, Instant graceEndsAt,
			String storeManageUrl) {
		return Mono.fromRunnable(() -> log.debug("Store billing issue for {}: {} in {}", mask(email), planName, storeName));
	}

	@Override
	public Mono<Void> sendPaymentReceipt(String email, String displayName, String planName, boolean yearly, long amount,
			String currency, Instant paidAt, Instant periodStart, Instant periodEnd, String paymentMethod, String receiptNumber,
			String manageUrl) {
		return Mono.fromRunnable(() -> log.debug("Payment receipt for {}: {} {} {}", mask(email), planName, amount, currency));
	}

	@Override
	public Mono<Void> sendPaymentFailed(String email, String displayName, String planName, long amount, String currency,
			Instant nextChargeAt, boolean halted, String manageUrl) {
		return Mono.fromRunnable(() -> log.debug("Payment failed for {}: {}", mask(email), planName));
	}

	@Override
	public Mono<Void> sendSubscriptionCancelled(String email, String displayName, String planName, Instant endsAt,
			String manageUrl) {
		return Mono.fromRunnable(() -> log.debug("Subscription cancelled for {}: {} until {}", mask(email), planName, endsAt));
	}

	@Override
	public Mono<Void> sendBackToFree(String email, String displayName, String oldPlanName, Long lockedCount,
			String freeAccounts, int freeDevices) {
		return Mono.fromRunnable(() -> log.debug("Back to free for {}: was {}", mask(email), oldPlanName));
	}

}
