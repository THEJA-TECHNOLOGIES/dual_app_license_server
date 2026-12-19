package app.dual.dual_license_server.business.event;

import java.time.Instant;
import java.util.List;

import app.dual.dual_license_server.business.BusinessRole;

/** Someone was invited (or re-invited) to a Business; the listener emails the join link. */
public record MemberInvitedEvent(String email, String businessName, String inviterName, BusinessRole businessRole,
		String token, Instant expiresAt, List<String> workspaceIds) {

	@Override
	public String toString() {
		return "MemberInvitedEvent[businessName=" + this.businessName + ", businessRole=" + this.businessRole
				+ ", expiresAt=" + this.expiresAt + "]";
	}

}
