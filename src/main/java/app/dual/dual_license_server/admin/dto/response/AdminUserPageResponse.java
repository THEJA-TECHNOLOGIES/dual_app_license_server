package app.dual.dual_license_server.admin.dto.response;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "A page of users, newest first, and how many match.")
public record AdminUserPageResponse(List<AdminUserResponse> items, long total) {
}
