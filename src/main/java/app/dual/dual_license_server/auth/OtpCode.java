package app.dual.dual_license_server.auth;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * The current sign-in code for one email. The id is the SHA-256 of the lower-case email, so
 * the email itself is not stored here, and a new request replaces the earlier code. Only a
 * keyed hash of the code is kept. MongoDB deletes the document after {@code expiresAt}.
 */
@Document("otp_codes")
public record OtpCode(@Id String id, String codeHash, int attempts, Instant expiresAt, EmailIntent intent) {

	/** A code stored before intents existed counts as sign-in, which never creates a user. */
	public EmailIntent intentOrSignIn() {
		return (this.intent != null) ? this.intent : EmailIntent.SIGN_IN;
	}

}
