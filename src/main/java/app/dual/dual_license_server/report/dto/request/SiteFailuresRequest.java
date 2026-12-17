package app.dual.dual_license_server.report.dto.request;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

@Schema(name = "SiteFailures", description = "A batch of site failure reports.")
public record SiteFailuresRequest(@Schema(description = "1 to 50 reports.") @NotNull @Size(min = 1, max = 50) List<@NotNull @Valid SiteFailureReportRequest> reports) {
}
