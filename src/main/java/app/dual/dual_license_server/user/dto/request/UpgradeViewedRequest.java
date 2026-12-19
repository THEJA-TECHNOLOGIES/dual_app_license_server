package app.dual.dual_license_server.user.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

@Schema(description = "Which screen showed the upgrade offer.")
public record UpgradeViewedRequest(@Schema(example = "LIMIT_SHEET") @NotNull Source source) {

	public enum Source {
		LIMIT_SHEET, SETTINGS, ACCOUNTS_BANNER, PLANS
	}

}
