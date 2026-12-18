package app.dual.dual_license_server.business.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = "Seats", description = "Seats: members using Dual App (suspended ones included) and pending invites each take one.")
public record SeatsResponse(@Schema(example = "2") int total, @Schema(example = "1") int used,
		@Schema(example = "1") int invited, @Schema(example = "0") int free) {
}
