package app.dual.dual_license_server.user.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

import app.dual.dual_license_server.business.dto.response.BusinessSummaryResponse;
import app.dual.dual_license_server.license.dto.response.LimitsResponse;
import app.dual.dual_license_server.user.User.Edition;

@Schema(name = "Me", description = "The signed-in user's profile.")
public record MeResponse(@Schema(example = "01936f39-0c1d-7a2b-8c3d-4e5f60718293") String id,
		@Schema(description = "Absent for an Apple user who hid their email.", example = "asha@example.com", nullable = true) String email,
		@Schema(description = "`free`, `plus` or `pro`.", example = "free") String planCode,
		@Schema(description = "Null only for accounts created before names were required.", example = "Asha Rao", nullable = true) String displayName,
		@Schema(description = "`PERSONAL` or `BUSINESS`. Null only for accounts created before editions existed.", example = "PERSONAL", nullable = true) Edition edition,
		@Schema(description = "What the plan allows (as in the license's `lim`).") LimitsResponse limits,
		@Schema(description = "The user's Business; null for Personal users.", nullable = true) BusinessSummaryResponse business) {
}
