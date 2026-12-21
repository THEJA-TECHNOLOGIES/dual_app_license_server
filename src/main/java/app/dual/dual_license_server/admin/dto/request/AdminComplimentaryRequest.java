package app.dual.dual_license_server.admin.dto.request;

import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import app.dual.dual_license_server.billing.BillingPeriod;
import app.dual.dual_license_server.billing.SubscriptionService;

@Schema(description = "Grant a complimentary subscription (OWNER only, reason required).")
public record AdminComplimentaryRequest(
		@NotBlank String planCode,
		@NotNull SubscriptionService.ComplimentaryMode mode,
		@Schema(description = "Required when mode is FIXED; must be in the future.", nullable = true) Instant expiresAt,
		@Schema(description = "Used when mode is RECURRING (defaults to MONTHLY).", nullable = true) BillingPeriod period,
		@Schema(description = "Business only; defaults to current Business seats.", nullable = true) @Min(1) Integer seats,
		@NotBlank @Size(min = 5, max = 500) String reason) {
}
