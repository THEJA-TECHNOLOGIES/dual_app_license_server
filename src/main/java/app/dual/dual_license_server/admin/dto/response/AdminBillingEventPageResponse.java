package app.dual.dual_license_server.admin.dto.response;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "A page of billing events, newest first, and how many match.")
public record AdminBillingEventPageResponse(List<AdminBillingEventResponse> items, long total) {
}
