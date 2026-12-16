package app.dual.dual_license_server.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/**
 * Development stand-in for a real email provider: logs the code at DEBUG so a developer can
 * sign in locally (enable with {@code logging.level.app.dual.dual_license_server.auth.LoggingEmailSender=DEBUG}).
 * Never active under {@code prod}, so production never logs codes.
 */
@Component
@Profile("!prod")
class LoggingEmailSender implements EmailSender {

	private static final Logger log = LoggerFactory.getLogger(LoggingEmailSender.class);

	@Override
	public Mono<Void> sendSignInCode(String email, String code) {
		return Mono.fromRunnable(() -> log.debug("Sign-in code for {}: {}", mask(email), code));
	}

	static String mask(String email) {
		int at = email.indexOf('@');
		return (at <= 1) ? "***" + email.substring(Math.max(at, 0)) : email.charAt(0) + "***" + email.substring(at);
	}

}
