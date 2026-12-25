package app.dual.dual_license_server.admin.dto.response;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "A page of subscriptions, newest first, and how many match.")
public record AdminSubscriptionPageResponse(List<AdminSubscriptionResponse> items, long total) {
}
