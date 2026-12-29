package app.dual.dual_license_server.auth;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * An Apple refresh token of a deleted user that Apple still has to revoke. {@code id} is the id of
 * the identity it came from; the token stays encrypted. Removed once Apple revoked it, or when
 * {@link AppleTokenService} gives up.
 */
@Document("apple_revocations")
public record AppleRevocation(@Id String id, String userId, String clientId, String refreshTokenEnc,
		@Indexed(name = "createdAt") Instant createdAt) {
}
