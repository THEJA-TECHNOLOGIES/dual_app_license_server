package app.dual.dual_license_server.admin.dto.response;

import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "The new Business. The Owner gets the invite by email; its link is never returned.")
public record AdminOnboardBusinessResponse(String businessId, Instant inviteExpiresAt) {
}
