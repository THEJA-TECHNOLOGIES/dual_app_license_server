package app.dual.dual_license_server.device;

import java.time.Instant;

import lombok.Builder;
import lombok.With;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * One app install of a user. {@code installId} is made by the app on first install and kept
 * in Keychain or Keystore. A device counts toward the plan limit while {@code revokedAt} is null.
 * The unique {@code (userId, installId)} index also serves lookups by {@code userId}.
 */
@With
@Builder
@Document("devices")
@CompoundIndex(name = "userId_installId_unique", def = "{ 'userId': 1, 'installId': 1 }", unique = true)
public record Device(@Id String id, String userId, String installId, Platform platform, String model,
		String appVersion, Instant createdAt, Instant lastSeenAt, Instant revokedAt, String osVersion,
		Instant wipeRequestedAt, Instant wipeDeliveredAt, RevokedReason revokedReason) {

	public enum Platform {
		ANDROID, IOS, MACOS, WINDOWS,
		/** The Business console in a browser: never counts toward the device limit and never gets a license. */
		WEB
	}

	/** Why the device was revoked; null while active, and for devices revoked before this was stored. */
	public enum RevokedReason {
		/** The device's own sign-out, or "sign out all". */
		SIGNED_OUT,
		/** This one device was removed: from another device, at the device limit, by a Business admin or by Theja staff. */
		REMOVED,
		/** The member was suspended or the user disabled; the app keeps its accounts. */
		SUSPENDED, WIPED, ACCOUNT_DELETED
	}

	public boolean isActive() {
		return this.revokedAt == null;
	}

	/** An app device that was removed and has not signed in again: the app must erase its accounts. */
	public boolean isRemoved() {
		return !isActive() && this.revokedReason == RevokedReason.REMOVED && this.platform != Platform.WEB;
	}

	public Device revoked(Instant at, RevokedReason reason) {
		return withRevokedAt(at).withRevokedReason(reason);
	}

	/** Same install signing in again: refresh what the app reported, mark seen, un-revoke. */
	public Device seenAgain(DeviceInfo info, Instant at) {
		return withPlatform(info.platform()).withModel(info.model())
			.withAppVersion(info.appVersion())
			.withOsVersion(info.osVersion())
			.withLastSeenAt(at)
			.withRevokedAt(null)
			.withRevokedReason(null);
	}

}
