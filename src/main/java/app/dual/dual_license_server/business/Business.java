package app.dual.dual_license_server.business;

import java.time.Instant;

import lombok.Builder;
import lombok.With;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * A company using the Business edition, set up by Theja (dev-only onboarding for now). Its people
 * are {@link BusinessMember}s; each member with {@code usesSeat} takes one of its seats.
 */
@With
@Builder
@Document("businesses")
public record Business(@Id String id, String name, String legalName, String gstin, String country, String address,
		String website, String industry, String teamSize, String billingEmail, String contactName,
		String contactPhoneEnc, String logoUrl, String ownerUserId, String planCode, int seats,
		LimitOverrides limitOverrides, Status status, String suspendedReason, Instant createdAt, Instant updatedAt) {

	public enum Status {
		ACTIVE, GRACE, RESTRICTED, SUSPENDED
	}

	/** Per-Business exceptions to the plan's limits; null fields keep the plan's value. */
	public record LimitOverrides(Integer maxWorkspaces, Integer maxLinkedAccountsPerWorkspace) {
	}

}
