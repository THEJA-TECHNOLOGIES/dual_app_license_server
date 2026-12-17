package app.dual.dual_license_server.linkedaccount.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

@Schema(name = "LinkedAccountOrder", description = "One item's position in the list.")
public record LinkedAccountOrderRequest(
		@Schema(example = "0f8b1c2d-3e4f-4a5b-8c6d-7e8f9a0b1c2d") @NotBlank String id,
		@Schema(example = "0") @NotNull Integer order) {
}
