package app.dual.dual_license_server.report.dto.response;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Every site support entry.")
public record SiteSupportListResponse(List<SiteSupportResponse> items) {
}
