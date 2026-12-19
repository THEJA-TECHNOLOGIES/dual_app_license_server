package app.dual.dual_license_server.billing.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = "PlanPrice", description = "A price in minor units (paise, cents); per seat for Business plans.")
public record PublicPriceResponse(@Schema(description = "The region whose price this is: the one asked for, or US as the fallback.", example = "IN") String region,
		@Schema(example = "INR") String currency, @Schema(example = "5000") long amount) {
}
