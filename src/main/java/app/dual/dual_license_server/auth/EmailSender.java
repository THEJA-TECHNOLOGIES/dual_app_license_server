package app.dual.dual_license_server.auth;

import reactor.core.publisher.Mono;

/**
 * Sends sign-in codes by email. The real provider (SES, Resend, Postmark) is chosen later; under
 * {@code prod} the app does not start without a bean of this type, because
 * {@link LoggingEmailSender} is not available there.
 */
public interface EmailSender {

	Mono<Void> sendSignInCode(String email, String code);

}
