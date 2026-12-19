package app.dual.dual_license_server.billing.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

@Schema(name = "Seats", description = "The new seat count: more apply now, fewer at the end of the paid period.")
public record SeatsRequest(@Schema(example = "15") @Min(1) @Max(10000) int seats) {
}
