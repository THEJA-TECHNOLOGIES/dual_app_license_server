package app.dual.dual_license_server.business.dto.response;

import java.util.Set;

import io.swagger.v3.oas.annotations.media.Schema;

import app.dual.dual_license_server.linkedaccount.LinkedAccount;

@Schema(name = "Policy", description = "Rules the Business sets for its members' apps.")
public record PolicyResponse(@Schema(description = "Lock required; always false while the plan has no App Lock.", example = "true") boolean requireLock, Set<LinkedAccount.Type> allowedTypes,
		@Schema(description = "Null: the plan's device limit.", example = "2", nullable = true) Integer maxDevicesPerMember,
		@Schema(description = "Whether the plan includes App Lock; when false, `requireLock` can't be turned on.", example = "true") boolean planAllowsAppLock) {
}
