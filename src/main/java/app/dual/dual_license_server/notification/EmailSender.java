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
	Mono<Void> sendAccountDeleted(String email, String displayName, Instant deletedAt);

	/** To Theja support: the Owner of {@code businessName} ({@code businessId}) asked for its deletion. */
	Mono<Void> sendDeletionRequest(String to, String businessName, String businessId, String reason, Instant requestedAt);

	/** "{@code inviterName} added you to Theja Admin as {@code role}, sign in at {@code consoleUrl}" to a new Theja staff member. */
	Mono<Void> sendStaffInvite(String email, String name, StaffRole role, String inviterName, String consoleUrl);

}
