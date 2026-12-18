package app.dual.dual_license_server.notification;

import java.time.Instant;

import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.business.BusinessRole;
import app.dual.dual_license_server.device.Device.Platform;

/**
 * Development stand-in for a real email provider: logs at DEBUG so a developer can sign in
 * locally (enable with {@code LOGGING_LEVEL_APP_DUAL_DUAL_LICENSE_SERVER_NOTIFICATION=DEBUG}). Never active under {@code prod}, so
 * production never logs codes.
 */
@Slf4j
@Component
@Profile("!prod")
class LoggingEmailSender implements EmailSender {

	@Override
	public Mono<Void> sendSignInCode(String email, String code) {
		return Mono.fromRunnable(() -> log.debug("Sign-in code for {}: {}", mask(email), code));
	}

	@Override
	public Mono<Void> sendWelcome(String email) {
		return Mono.fromRunnable(() -> log.debug("Welcome email for {}", mask(email)));
	}

	@Override
	public Mono<Void> sendNewDeviceAlert(String email, Platform platform, String model) {
		return Mono.fromRunnable(() -> log.debug("New device email for {}: {} {}", mask(email), platform, model));
	}

	@Override
	public Mono<Void> sendBusinessInvite(String email, String businessName, String inviterName, BusinessRole role,
			String token, Instant expiresAt) {
		return Mono.fromRunnable(() -> log.debug("Business invite for {} to {} as {} (until {}): token {}", mask(email),
				businessName, role, expiresAt, token));
	}

	static String mask(String email) {
		int at = email.indexOf('@');
		return (at <= 1) ? "***" + email.substring(Math.max(at, 0)) : email.charAt(0) + "***" + email.substring(at);
	}

	@Override
	public Mono<Void> sendStaffInvite(String email, String name, String consoleUrl) {
		return Mono.fromRunnable(() -> log.debug("Theja Admin invite for {}: sign in at {}", mask(email), consoleUrl));
	}

}
