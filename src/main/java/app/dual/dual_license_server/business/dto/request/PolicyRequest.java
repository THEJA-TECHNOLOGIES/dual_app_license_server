package app.dual.dual_license_server.business.dto.request;

import java.util.Set;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import app.dual.dual_license_server.linkedaccount.LinkedAccount;

@Schema(name = "PolicyUpdate", description = "The whole policy. Narrowing it blocks only new linked accounts and new devices; nothing existing changes.")
public record PolicyRequest(
		@Schema(description = "Dual App must be locked (PIN or biometrics) for members.", example = "true") @NotNull Boolean requireLock,
		@Schema(description = "Linked account types allowed in this Business.") @NotNull @Size(min = 1) Set<LinkedAccount.Type> allowedTypes,
		@Schema(description = "Devices per member, 1 or more and within the plan's limit; null for the plan's limit.", example = "2", nullable = true) Integer maxDevicesPerMember) {
}
