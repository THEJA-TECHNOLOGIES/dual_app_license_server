package app.dual.dual_license_server.auth;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import app.dual.dual_license_server.device.DeviceInfo;

/**
 * A sign-in that stopped at the device limit. The id is the SHA-256 of the value given to the
 * app; it works once, for 5 minutes (TTL index on {@code expiresAt}).
 */
@Document("pending_sign_ins")
public record PendingSignIn(@Id String id, String userId, DeviceInfo device,
		@Indexed(name = "expiresAt_ttl", expireAfter = "0s") Instant expiresAt) {
}
