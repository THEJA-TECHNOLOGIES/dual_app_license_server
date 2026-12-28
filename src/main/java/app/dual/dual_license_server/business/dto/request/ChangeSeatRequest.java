package app.dual.dual_license_server.business.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

@Schema(name = "ChangeSeat", description = "Whether the member has a Dual App seat.")
public record ChangeSeatRequest(@Schema(example = "true") @NotNull Boolean usesSeat) {
}
