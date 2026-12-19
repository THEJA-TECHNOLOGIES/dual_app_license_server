package app.dual.dual_license_server.user.event;

import java.time.Instant;

/**
 * An account was deleted; the listener emails the old address. {@code storeSubscriptionActive}:
 * an App Store or Google Play subscription still renews (only the user can cancel it).
 */
public record AccountDeletedEvent(String email, String displayName, Instant deletedAt, boolean storeSubscriptionActive) {

	@Override
	public String toString() {
		return "AccountDeletedEvent[deletedAt=" + this.deletedAt + "]";
	}

}
