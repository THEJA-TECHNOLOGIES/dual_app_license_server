package app.dual.dual_license_server.business;

import java.time.Instant;

import lombok.Builder;
import lombok.With;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * A user's membership of a Business (a user belongs to at most one). {@code businessRole} is
 * null for plain members; exactly one member is OWNER. A suspended member keeps the seat.
 * {@code accessChangedAt} is set whenever the member's workspace access changes, so Dual App's
 * next sync gets the full list.
 */
@With
@Builder
@Document("business_members")
@CompoundIndex(name = "businessId_userId_unique", def = "{ 'businessId': 1, 'userId': 1 }", unique = true)
public record BusinessMember(@Id String id, String businessId, @Indexed(name = "userId_unique", unique = true) String userId,
		BusinessRole businessRole, boolean usesSeat, Status status, String suspendedReason, String invitedBy,
		Instant joinedAt, Instant accessChangedAt) {

	public enum Status {
		ACTIVE, SUSPENDED
	}

}
