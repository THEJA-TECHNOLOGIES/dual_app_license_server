package app.dual.dual_license_server.business.dto.request;

import java.util.Set;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import app.dual.dual_license_server.linkedaccount.LinkedAccount;

@Schema(name = "WorkspaceCreate", description = "A new workspace (one customer of the Business).")
public record WorkspaceRequest(
		@Schema(description = "Trimmed, 1 to 80 characters; unique among the Business's workspaces (case ignored).", example = "Sunrise Bakery") @NotBlank @Size(max = 200) String name,
		@Schema(example = "Instagram and WhatsApp for the Bandra outlet.", nullable = true) @Size(max = 1000) String notes,
		@Schema(description = "`#RRGGBB`.", example = "#F59E0B", nullable = true) @Pattern(regexp = "^#[0-9A-Fa-f]{6}$", message = "must be #RRGGBB") String color,
		@Schema(description = "Linked account types that may be added; omit for all.", nullable = true) @Size(min = 1) Set<LinkedAccount.Type> allowedTypes,
		@Schema(description = "An active member (not Billing) who becomes the workspace's MANAGER.", nullable = true) String managerUserId) {
}
