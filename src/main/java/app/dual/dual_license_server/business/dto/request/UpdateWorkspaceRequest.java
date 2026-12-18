package app.dual.dual_license_server.business.dto.request;

import java.util.Set;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import app.dual.dual_license_server.linkedaccount.LinkedAccount;

@Schema(name = "WorkspaceUpdate", description = "Fields to change; null fields stay as they are. Narrowing `allowedTypes` keeps existing linked accounts and only blocks adding new ones.")
public record UpdateWorkspaceRequest(
		@Schema(example = "Sunrise Bakery", nullable = true) @Size(max = 200) String name,
		@Schema(nullable = true) @Size(max = 1000) String notes,
		@Schema(example = "#F59E0B", nullable = true) @Pattern(regexp = "^#[0-9A-Fa-f]{6}$", message = "must be #RRGGBB") String color,
		@Schema(nullable = true) @Size(min = 1) Set<LinkedAccount.Type> allowedTypes) {
}
