package app.dual.dual_license_server.business;

import java.time.Instant;
import java.util.EnumSet;
import java.util.Set;

import lombok.Builder;
import lombok.With;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import app.dual.dual_license_server.linkedaccount.LinkedAccount;

/**
 * A company using the Business edition, set up by Theja (dev-only onboarding for now). Its people
 * are {@link BusinessMember}s; each member with {@code usesSeat} takes one of its seats.
 * {@code deletionRequestedAt} and {@code deletionRequestReason} record the Owner's deletion request;
 * {@code deletedAt} is set when Theja deletes it (status DELETED).
 */
@With
@Builder
@Document("businesses")
public record Business(@Id String id, String name, String legalName, String gstin, String country, String address,
		String website, String industry, String teamSize, String billingEmail, String contactName,
		String contactPhoneEnc, String logoUrl, String ownerUserId, String planCode, int seats,
		LimitOverrides limitOverrides, Status status, String suspendedReason, Instant createdAt, Instant updatedAt,
		Policy policy, Instant deletionRequestedAt, String deletionRequestReason, Instant deletedAt) {

	public enum Status {
		ACTIVE, GRACE, RESTRICTED, SUSPENDED,
		/** Closed by Theja: a tombstone kept for invoices and tax; refused everywhere like a suspended one. */
		DELETED
	}

	/** Per-Business exceptions to the plan's limits; null fields keep the plan's value. */
	public record LimitOverrides(Integer maxWorkspaces, Integer maxLinkedAccountsPerWorkspace) {
	}

	/**
	 * Rules for members' apps: lock required, allowed linked account types, devices per member
	 * (null: the plan's limit).
	 */
	public record Policy(boolean requireLock, Set<LinkedAccount.Type> allowedTypes, Integer maxDevicesPerMember) {
	}

	/** The policy, with defaults when missing: no lock, all types, the plan's device limit. */
	public Policy policyOrDefault() {
		Policy p = (this.policy != null) ? this.policy : new Policy(false, null, null);
		return (p.allowedTypes() != null) ? p : new Policy(p.requireLock(), EnumSet.allOf(LinkedAccount.Type.class), p.maxDevicesPerMember());
	}

}
