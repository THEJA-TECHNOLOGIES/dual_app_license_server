package app.dual.dual_license_server.business.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = "Usage", description = "How many are used and the limit (-1 = unlimited).")
public record UsageResponse(@Schema(example = "3") long used, @Schema(example = "5") int limit) {
}
