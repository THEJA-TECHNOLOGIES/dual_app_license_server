package app.dual.dual_license_server.business.dto.response;

import java.time.Instant;
import java.util.Map;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = "AuditEvent", description = "One audit log entry.")
public record AuditEventResponse(@Schema(example = "01936f3a-7b2c-7d4e-9f10-2a3b4c5d6e7f") String id,
		@Schema(example = "2026-12-17T10:00:00Z") Instant createdAt,
		@Schema(example = "01936f3a-7b2c-7d4e-9f10-2a3b4c5d6e7f") String actorUserId,
		@Schema(example = "Asha Rao", nullable = true) String actorName,
		@Schema(description = "OWNER, ADMIN, BILLING, MANAGER or MEMBER.", example = "ADMIN") String actorRole,
		@Schema(example = "member.suspend") String action,
		@Schema(description = "MEMBER, INVITE, BUSINESS, POLICY, WORKSPACE or LINKED_ACCOUNT.", example = "MEMBER") String targetType,
		@Schema(nullable = true) String targetId,
		@Schema(example = "Ravi Kumar", nullable = true) String targetLabel,
		@Schema(nullable = true) String workspaceId,
		@Schema(example = "Bakery", nullable = true) String workspaceName,
		@Schema(description = "Small labels, e.g. `from`/`to` of a role change.", nullable = true) Map<String, Object> details,
		@Schema(example = "Left the company", nullable = true) String reason,
		@Schema(example = "Chrome · macOS", nullable = true) String deviceLabel,
		@Schema(example = "203.0.113.7", nullable = true) String ip) {
}
