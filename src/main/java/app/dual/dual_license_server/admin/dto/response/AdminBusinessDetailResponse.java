package app.dual.dual_license_server.admin.dto.response;

import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;

import app.dual.dual_license_server.business.Business;
import app.dual.dual_license_server.business.dto.response.BusinessLimitsResponse;
import app.dual.dual_license_server.business.dto.response.PolicyResponse;
import app.dual.dual_license_server.business.dto.response.SeatsResponse;

@Schema(description = "One Business for Theja Admin. The contact phone is masked.")
public record AdminBusinessDetailResponse(String id, String name, @Schema(nullable = true) String legalName,
		@Schema(nullable = true) String gstin, @Schema(nullable = true) String country, @Schema(nullable = true) String address,
		@Schema(nullable = true) String website, @Schema(nullable = true) String industry, @Schema(nullable = true) String teamSize,
		@Schema(nullable = true) String billingEmail, @Schema(nullable = true) String contactName,
		@Schema(example = "+91 ••••• ••118", nullable = true) String contactPhoneMasked, @Schema(nullable = true) String logoUrl,
		Owner owner, String planCode, SeatsResponse seats, Limits limits, PolicyResponse policy, Business.Status status,
		@Schema(nullable = true) String suspendedReason, Counts counts, Instant createdAt, @Schema(nullable = true) Instant updatedAt,
		@Schema(description = "When the Owner asked for deletion.", nullable = true) Instant deletionRequestedAt,
		@Schema(description = "The Owner's reason for asking.", nullable = true) String deletionRequestReason,
		@Schema(description = "When Theja deleted it (status DELETED).", nullable = true) Instant deletedAt,
		@Schema(description = "Active complimentary subscription granted by Theja Admin.", nullable = true) AdminComplimentarySubscriptionResponse complimentarySubscription) {

	@Schema(name = "AdminBusinessOwner", description = "The Owner once joined; before that, the pending invite (email masked).")
	public record Owner(boolean joined, @Schema(nullable = true) String userId, @Schema(nullable = true) String name,
			@Schema(nullable = true) String email, @Schema(nullable = true) String inviteEmailMasked,
			@Schema(nullable = true) Instant inviteExpiresAt) {
	}

	@Schema(name = "AdminBusinessLimits", description = "The plan's limits, the Business's overrides (null: none) and the limits that apply.")
	public record Limits(BusinessLimitsResponse plan, @Schema(nullable = true) Business.LimitOverrides override,
			BusinessLimitsResponse effective) {
	}

	@Schema(name = "AdminBusinessCounts")
	public record Counts(long members, long pendingInvites, long workspaces, long linkedAccounts) {
	}

}
