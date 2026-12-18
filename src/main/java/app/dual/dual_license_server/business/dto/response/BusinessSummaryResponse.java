package app.dual.dual_license_server.business.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

import app.dual.dual_license_server.business.Business;
import app.dual.dual_license_server.business.BusinessRole;

@Schema(name = "BusinessSummary", description = "The caller's Business.")
public record BusinessSummaryResponse(@Schema(example = "01936f3a-7b2c-7d4e-9f10-2a3b4c5d6e7f") String id,
		@Schema(example = "Acme Digital") String name,
		@Schema(description = "Null for a plain member.", example = "ADMIN", nullable = true) BusinessRole role,
		@Schema(example = "ACTIVE") Business.Status status,
		@Schema(description = "The Business's rules for this member's apps.") PolicyResponse policy) {
}
