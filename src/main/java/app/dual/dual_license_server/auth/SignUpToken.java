package app.dual.dual_license_server.auth;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.PersistenceCreator;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import app.dual.dual_license_server.user.Identity.Provider;
import app.dual.dual_license_server.user.SignInIdentity;

/**
 * A verified Google/Apple identity that had no account at sign-in, kept so the app can offer
 * "create one?" without asking the user to pick their account again. The id is the SHA-256 of
 * the value given to the app; it works once, for 10 minutes (TTL index on {@code expiresAt}).
 */
@Document("sign_up_tokens")
public record SignUpToken(@Id String id, Provider provider, String subject, String email, String name,
		@Indexed(name = "expiresAt_ttl", expireAfter = "0s") Instant expiresAt, String clientId) {

	@PersistenceCreator
	public SignUpToken {
	}

	public SignUpToken(String id, Provider provider, String subject, String email, String name, Instant expiresAt) {
		this(id, provider, subject, email, name, expiresAt, null);
	}

	/** Only issued for a verified email, so the identity it restores is verified too. */
	public SignInIdentity identity() {
		return new SignInIdentity(this.provider, this.subject, this.email, true, this.name, this.clientId);
	}

}
