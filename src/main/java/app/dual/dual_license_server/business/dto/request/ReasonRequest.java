package app.dual.dual_license_server.business.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;

@Schema(name = "Reason", description = "Why. Required to suspend (shown to the member when they try to sign in); optional to remove.")
public record ReasonRequest(@Schema(example = "On leave", nullable = true) @Size(max = 500) String reason) {
}
