package app.dual.dual_license_server.business.event;

import java.time.Instant;

/** A new Business's Owner was invited (dev onboarding); the listener emails the join link. */
public record BusinessOwnerInvitedEvent(String email, String ownerName, String businessName, String token,
		Instant expiresAt, String planCode, int seats) {

	@Override
	public String toString() {
		return "BusinessOwnerInvitedEvent[businessName=" + this.businessName + ", expiresAt=" + this.expiresAt + "]";
	}

}
