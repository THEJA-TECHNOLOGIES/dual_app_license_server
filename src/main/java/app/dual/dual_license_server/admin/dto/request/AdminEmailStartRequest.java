package app.dual.dual_license_server.admin.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(description = "A staff email (in the allowed Google Workspace domain).")
public record AdminEmailStartRequest(@Schema(example = "ravi@theja.in") @NotBlank @Email @Size(max = 254) String email) {
}
