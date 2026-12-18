package app.dual.dual_license_server.admin.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(description = "Why, for the audit log (5 to 500 characters).")
public record AdminReasonRequest(@Schema(example = "User asked on ticket 4821") @NotBlank @Size(min = 5, max = 500) String reason) {
}
