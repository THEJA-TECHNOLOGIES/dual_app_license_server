package app.dual.dual_license_server.auth;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * The current sign-in code for one email. {@code id} is the SHA-256 of the normalized email,
 * {@code codeHash} an HMAC of email and code with the server pepper (never the code), and
 * {@code intent} what the code was requested for. Deleted on use, after 5 wrong attempts, or by
 * the TTL index when {@code expiresAt} passes.
 */
@Document("otp_codes")
public record OtpCode(@Id String id, String codeHash, int attempts,
		@Indexed(name = "expiresAt_ttl", expireAfter = "0s") Instant expiresAt, SignInIntent intent) {

	/** A code stored before intents existed counts as sign-in, which never creates a user. */
	public SignInIntent intentOrSignIn() {
		return (this.intent != null) ? this.intent : SignInIntent.SIGN_IN;
	}

}
