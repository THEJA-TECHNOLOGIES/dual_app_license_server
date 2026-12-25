package app.dual.dual_license_server.admin;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * A staff sign-in between the email code and TOTP, or a signed-in member's unfinished new authenticator (id {@code enrol:<staffId>}). The id is the SHA-256 of the {@code pendingToken};
 * single use, 5 minutes (TTL index on {@code expiresAt}), removed after the fifth wrong code.
 * {@code secretEnc} is the new, not yet active TOTP secret; null when an existing authenticator is asked for.
 */
@Document("staff_pending_sign_ins")
public record StaffPendingSignIn(@Id String id, String staffId, int attempts,
		@Indexed(name = "expiresAt_ttl", expireAfter = "0s") Instant expiresAt, String secretEnc) {
}
