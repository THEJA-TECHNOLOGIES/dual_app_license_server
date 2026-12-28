package app.dual.dual_license_server.business;

import java.time.Instant;
import java.util.List;

import lombok.Builder;
import lombok.With;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * An invitation of one email to a Business, valid 7 days. Only hashes of the email and the link
 * token are searchable; the email is kept encrypted for lists. Joining sets {@code usedAt} (so
 * the preview can say USED); the record is removed 30 days after {@code expiresAt}.
 * {@code usesSeat} is false for Billing members and for an Owner who chose not to use Dual App.
 * {@code workspaceRoles} are given on join (workspaces archived meanwhile are skipped).
 * {@code inviteeName} is the name given at onboarding (Owner invites only), used when the sign-up sends
 * none; removed once the invite is used.
 */
@With
@Builder
@Document("business_invites")
@CompoundIndex(name = "businessId_emailHash_unique", def = "{ 'businessId': 1, 'emailHash': 1 }", unique = true)
public record BusinessInvite(@Id String id, String businessId, @Indexed(name = "emailHash") String emailHash,
		String emailEnc, BusinessRole businessRole, boolean usesSeat, String invitedBy,
		@Indexed(name = "tokenHash_unique", unique = true) String tokenHash, Instant createdAt,
		@Indexed(name = "expiresAt_ttl", expireAfter = "30d") Instant expiresAt, Instant usedAt,
		List<WorkspaceGrant> workspaceRoles, String inviteeName) {

	/** A workspace role to give on join. */
	public record WorkspaceGrant(String workspaceId, WorkspaceRole role) {
	}

	/** Not used and not expired at {@code now}. */
	public boolean isPending(Instant now) {
		return this.usedAt == null && this.expiresAt.isAfter(now);
	}

}
