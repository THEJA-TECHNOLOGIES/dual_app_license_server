package app.dual.dual_license_server.business.dto.response;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = "AuditPage", description = "A page of audit events, newest first, and how many match in all.")
public record AuditPageResponse(List<AuditEventResponse> items, @Schema(example = "120") long total) {
}
