package app.dual.dual_license_server.auth;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import app.dual.dual_license_server.device.DeviceInfo;

/**
 * A console sign-in waiting for the authenticator code: the email code was right and the user has
 * 2-step on. Single use, 5 minutes, 5 wrong codes.
 *
 * @param id SHA-256 of the pending token (the token itself is never stored)
 */
@Document("console_totp_pending")
public record ConsoleTotpPending(@Id String id, String userId, DeviceInfo device, String inviteToken, int attempts,
		@Indexed(name = "expiresAt_ttl", expireAfter = "0s") Instant expiresAt) {

	@Override
	public String toString() {
		return "ConsoleTotpPending[userId=" + this.userId + ", expiresAt=" + this.expiresAt + "]";
	}

}
