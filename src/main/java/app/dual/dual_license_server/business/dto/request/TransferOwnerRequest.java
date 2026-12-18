package app.dual.dual_license_server.business.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;

@Schema(name = "TransferOwner", description = "The active Admin or Billing member who becomes the Owner.")
public record TransferOwnerRequest(@Schema(example = "01936f3a-7b2c-7d4e-9f10-2a3b4c5d6e7f") @NotBlank String userId) {
}
