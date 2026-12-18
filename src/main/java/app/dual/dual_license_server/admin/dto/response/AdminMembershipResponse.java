package app.dual.dual_license_server.admin.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

import app.dual.dual_license_server.business.BusinessMember;
import app.dual.dual_license_server.business.BusinessRole;

@Schema(description = "The user's Business membership.")
public record AdminMembershipResponse(String businessId, String businessName,
		@Schema(description = "Null for a plain member.", nullable = true) BusinessRole businessRole, BusinessMember.Status status) {
}
