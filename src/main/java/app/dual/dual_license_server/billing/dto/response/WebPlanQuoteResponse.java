package app.dual.dual_license_server.billing.dto.response;

import java.math.BigDecimal;
import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = "WebPlanQuote", description = "What a plan costs now, in rupees including GST.")
public record WebPlanQuoteResponse(
		@Schema(description = "The full price on Free; for a higher plan the difference for the days left; 0 for a lower one.", example = "50") BigDecimal dueToday,
		@Schema(description = "The plan's price at the next renewal.", example = "149") BigDecimal nextAmount, Instant nextOn) {
}
