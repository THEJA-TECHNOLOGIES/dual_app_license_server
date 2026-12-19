package app.dual.dual_license_server.business.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(name = "DeletionRequest", description = "Why the Business should be deleted (5 to 500 characters); sent to Theja support.")
public record DeletionRequestRequest(@Schema(example = "We are closing the company") @NotBlank @Size(min = 5, max = 500) String reason) {
}
