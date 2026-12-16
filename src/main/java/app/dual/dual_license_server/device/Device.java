package app.dual.dual_license_server.device;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * One app install of a user. {@code installId} is made by the app on first install and kept
 * in Keychain or Keystore. A device counts toward the plan limit while {@code revokedAt} is null.
 */
@Document("devices")
public record Device(@Id String id, String userId, String installId, Platform platform, String model,
		String appVersion, Instant createdAt, Instant lastSeenAt, Instant revokedAt) {

	public enum Platform {
		ANDROID, IOS, MACOS, WINDOWS
	}

	public boolean isActive() {
		return this.revokedAt == null;
	}

	/** Same install signing in again: refresh what the app reported, mark seen, un-revoke. */
	public Device seenAgain(DeviceInfo info, Instant at) {
		return new Device(this.id, this.userId, this.installId, info.platform(), info.model(), info.appVersion(),
				this.createdAt, at, null);
	}

	public Device seenAt(Instant at) {
		return new Device(this.id, this.userId, this.installId, this.platform, this.model, this.appVersion,
				this.createdAt, at, this.revokedAt);
	}

	public Device revoked(Instant at) {
		return new Device(this.id, this.userId, this.installId, this.platform, this.model, this.appVersion,
				this.createdAt, this.lastSeenAt, at);
	}

}
