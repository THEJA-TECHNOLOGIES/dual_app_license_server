package app.dual.dual_license_server.admin.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(description = "An internal note (1 to 2000 characters). Staff only; never shown to the customer.")
public record NoteRequest(@Schema(example = "Called the Owner; renewal expected next week.") @NotBlank @Size(max = 2000) String text) {
}
