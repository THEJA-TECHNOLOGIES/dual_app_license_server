package app.dual.dual_license_server.business;

import java.time.Instant;
import java.util.Map;

import lombok.Builder;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * One entry of a Business's audit log: who did what to which target, from which device and IP.
 * Append-only (never deleted, and updated only to remove a deleted user's name and IP address). {@code details} holds small labels only, never
 * identifiers, codes or tokens. {@code actorRole} is OWNER, ADMIN, BILLING, MANAGER or MEMBER.
 * Theja staff actions have {@code actorType} STAFF, {@code scope} THEJA, the staff id as
 * {@code actorUserId} and the staff role as {@code actorRole}; events without these fields are
 * USER and BUSINESS.
 */
@Builder
@Document("audit_events")
@CompoundIndex(name = "businessId_createdAt", def = "{ 'businessId': 1, 'createdAt': -1 }")
@CompoundIndex(name = "businessId_actorUserId_createdAt", def = "{ 'businessId': 1, 'actorUserId': 1, 'createdAt': -1 }")
public record AuditEvent(@Id String id, String businessId, String actorUserId, String actorName, String actorRole, String action,
		String targetType, String targetId, String targetLabel, String workspaceId, Map<String, Object> details, String reason,
		String deviceLabel, String ip, Instant createdAt, ActorType actorType, Scope scope) {

	public enum ActorType {
		USER, STAFF
	}

	/** BUSINESS: shown in the Business console's audit; THEJA: Theja Admin only. */
	public enum Scope {
		BUSINESS, THEJA
	}

}
