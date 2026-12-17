package app.dual.dual_license_server.report.dto.request;

import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import app.dual.dual_license_server.device.Device.Platform;
import app.dual.dual_license_server.linkedaccount.LinkedAccount;
import app.dual.dual_license_server.linkedaccount.LinkedAccount.Type;
import app.dual.dual_license_server.report.SiteFailure.Kind;

@Schema(name = "SiteFailureReport", description = "One website that failed to load. Only the host is sent, never a path, query or page content.")
public record SiteFailureReportRequest(
		@Schema(example = "CUSTOM") @NotNull Type type,
		@Schema(description = "Lower-case host only.", example = "mail.example.com") @NotBlank @Size(max = 253) @Pattern(regexp = LinkedAccount.HOST_PATTERN, message = "must be a lower-case host name") String domain,
		@Schema(example = "BLANK_PAGE") @NotNull Kind kind,
		@Schema(description = "Engine or HTTP error code, if any.", example = "ERR_CONNECTION_RESET", nullable = true) @Size(max = 64) String errorCode,
		@Schema(example = "ANDROID") @NotNull Platform platform,
		@Schema(example = "15") @NotBlank @Size(max = 32) String osVersion,
		@Schema(example = "3.0.0") @NotBlank @Size(max = 32) String appVersion,
		@Schema(description = "Web engine version.", example = "131.0.6778.39", nullable = true) @Size(max = 64) String engineVersion,
		@Schema(example = "2026-12-17T09:58:00Z") @NotNull Instant occurredAt) {
}
