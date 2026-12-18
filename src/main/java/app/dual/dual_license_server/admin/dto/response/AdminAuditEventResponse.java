package app.dual.dual_license_server.admin.dto.response;

import java.time.Instant;
import java.util.Map;

import io.swagger.v3.oas.annotations.media.Schema;

import app.dual.dual_license_server.business.AuditEvent;

@Schema(description = "An audit event: a Business user's action (USER, BUSINESS) or a Theja staff action (STAFF, THEJA). `actorUserId` is a user id or a staff id.")
public record AdminAuditEventResponse(String id, AuditEvent.ActorType actorType, AuditEvent.Scope scope, String actorUserId,
		@Schema(nullable = true) String actorName, String actorRole, @Schema(example = "user.disable") String action,
		@Schema(nullable = true) String targetType, @Schema(nullable = true) String targetId,
		@Schema(nullable = true) String targetLabel, @Schema(nullable = true) String businessId,
		@Schema(nullable = true) String workspaceId, @Schema(nullable = true) Map<String, Object> details,
		@Schema(nullable = true) String reason, @Schema(nullable = true) String deviceLabel, @Schema(nullable = true) String ip,
		Instant createdAt) {
}
