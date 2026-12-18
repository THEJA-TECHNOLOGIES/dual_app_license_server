package app.dual.dual_license_server.business;

import java.time.Instant;
import java.util.Map;

import lombok.Builder;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * One entry of a Business's audit log: who did what to which target, from which device and IP.
 * Append-only (never updated or deleted). {@code details} holds small labels only, never
 * identifiers, codes or tokens. {@code actorRole} is OWNER, ADMIN, BILLING, MANAGER or MEMBER.
 */
@Builder
@Document("audit_events")
@CompoundIndex(name = "businessId_createdAt", def = "{ 'businessId': 1, 'createdAt': -1 }")
@CompoundIndex(name = "businessId_actorUserId_createdAt", def = "{ 'businessId': 1, 'actorUserId': 1, 'createdAt': -1 }")
public record AuditEvent(@Id String id, String businessId, String actorUserId, String actorName, String actorRole, String action,
		String targetType, String targetId, String targetLabel, String workspaceId, Map<String, Object> details, String reason,
		String deviceLabel, String ip, Instant createdAt) {
}
