package app.dual.dual_license_server.admin.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;

@Schema(description = "A plan's limits; -1 means unlimited. Workspace fields and included seats are 0 for Personal plans.")
public record PlanLimitsRequest(@Min(-1) int maxDevices, @Min(-1) int maxLinkedAccounts, boolean desktop, boolean sync,
		boolean loginSync, boolean appLock, @Min(-1) int maxWorkspaces, @Min(-1) int maxLinkedAccountsPerWorkspace,
		@Min(0) int includedSeats) {
}
