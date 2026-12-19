package app.dual.dual_license_server.common.security;

import java.time.Instant;

/** A refresh-token reuse revoked the live sessions of a device; the listener emails the user. */
public record SignedOutForSafetyEvent(String userId, String deviceId, Instant revokedAt) {
}
