package app.dual.dual_license_server.admin.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

@Schema(description = "Whether the member has a Dual App seat, and why.")
public record AdminSeatRequest(@Schema(example = "true") @NotNull Boolean usesSeat,
		@Schema(example = "Owner wants to use Dual App, ticket 5310") @NotBlank @Size(min = 5, max = 500) String reason) {
}
