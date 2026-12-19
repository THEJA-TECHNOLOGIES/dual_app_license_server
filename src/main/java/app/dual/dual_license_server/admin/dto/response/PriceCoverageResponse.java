package app.dual.dual_license_server.admin.dto.response;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

import app.dual.dual_license_server.billing.BillingPeriod;

@Schema(description = "A paid plan's regions and periods without an active price (regions with any price, plus US).")
public record PriceCoverageResponse(@Schema(example = "pro") String planCode, List<Missing> missing) {

	public record Missing(@Schema(example = "IN") String region, BillingPeriod period) {
	}

}
