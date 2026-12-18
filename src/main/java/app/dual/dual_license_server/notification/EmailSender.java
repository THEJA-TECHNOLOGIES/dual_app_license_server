package app.dual.dual_license_server.notification;

import java.time.Instant;

import reactor.core.publisher.Mono;

import app.dual.dual_license_server.business.BusinessRole;
import app.dual.dual_license_server.device.Device.Platform;

/**
 * Sends user emails. The real provider (SES, Resend, Postmark) is chosen later; under
 * {@code prod} the app does not start without a bean of this type, because
 * {@link LoggingEmailSender} is not available there. Implementations must not block.
 */
public interface EmailSender {

	Mono<Void> sendSignInCode(String email, String code);

	Mono<Void> sendWelcome(String email);

	Mono<Void> sendNewDeviceAlert(String email, Platform platform, String model);

	/** An invite to join a Business, with the link token (never log it in production senders). */
	Mono<Void> sendBusinessInvite(String email, String businessName, String inviterName, BusinessRole role, String token,
			Instant expiresAt);

	/** "You're invited to Theja Admin, sign in at {@code consoleUrl}" to a new Theja staff member. */
	Mono<Void> sendStaffInvite(String email, String name, String consoleUrl);

}
