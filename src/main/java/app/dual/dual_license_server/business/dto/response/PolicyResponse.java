package app.dual.dual_license_server.business.dto.response;

import java.util.Set;

import io.swagger.v3.oas.annotations.media.Schema;

import app.dual.dual_license_server.linkedaccount.LinkedAccount;

@Schema(name = "Policy", description = "Rules the Business sets for its members' apps.")
public record PolicyResponse(@Schema(example = "true") boolean requireLock, Set<LinkedAccount.Type> allowedTypes,
		@Schema(description = "Null: the plan's device limit.", example = "2", nullable = true) Integer maxDevicesPerMember) {
}
