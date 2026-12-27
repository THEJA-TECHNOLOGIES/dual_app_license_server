package app.dual.dual_license_server.user;

import java.time.Instant;

import lombok.Builder;
import lombok.With;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * A person with an account. Created only by an explicit sign-up (an email code requested with
 * {@code SIGN_UP}, a Google/Apple sign-in with {@code SIGN_UP}, or {@code POST /v1/auth/oauth/sign-up});
 * signing in never creates a user.
 *
 * @param email lower-case and unique; always present for users created now (sign-up requires a
 * verified email). Only users created before that rule by an Apple sign-in without the email
 * scope may have none, which the partial unique index allows.
 * @param planCode {@code free}, {@code plus} or {@code pro}
 * @param displayName trimmed, 1 to 80 characters; required at sign-up, null only for users created
 * before names existed
 * @param redactedAt when a DELETED user's name, email and phone were last removed from billing events (and first from the audit log)
 * @param edition {@code PERSONAL} for every sign-up; {@code BUSINESS} is not used yet
 */
@With
@Builder
@Document("users")
public record User(@Id String id,
		@Indexed(name = "email_unique_when_present", unique = true,
				partialFilter = "{ 'email': { '$type': 2 } }") String email,
		Status status, String planCode, Instant createdAt, Instant lastSignInAt, String displayName,
		Edition edition, String businessId, Instant deletedAt, String consoleTotpSecretEnc, Boolean consoleTotpEnabled,
		Long consoleTotpLastStep, Instant redactedAt) {

	public static final String DEFAULT_PLAN = "free";

	public enum Status {
		ACTIVE, DISABLED,
		/** Account deleted: a tombstone without personal fields, kept for counts. */
		DELETED
	}

	public enum Edition {
		PERSONAL, BUSINESS
	}

	public boolean isActive() {
		return this.status == Status.ACTIVE;
	}

}
