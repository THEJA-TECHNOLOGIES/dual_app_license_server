package app.dual.dual_license_server.user.event;

import java.time.Instant;

/** An account was deleted; the listener emails the old address. */
public record AccountDeletedEvent(String email, String displayName, Instant deletedAt) {

	@Override
	public String toString() {
		return "AccountDeletedEvent[deletedAt=" + this.deletedAt + "]";
	}

}
