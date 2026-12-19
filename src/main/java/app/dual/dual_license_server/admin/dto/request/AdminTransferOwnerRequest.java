package app.dual.dual_license_server.admin.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(description = "The new Owner (an active Admin or Billing member) and why.")
public record AdminTransferOwnerRequest(@NotBlank String userId,
		@Schema(example = "Owner left the company, ticket 5301") @NotBlank @Size(min = 5, max = 500) String reason) {
}
