package app.dual.dual_license_server.admin;

import java.time.Instant;

import lombok.Builder;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * An internal note by Theja staff on a user or a Business. Never edited or deleted, never shown
 * outside Theja Admin, not audited.
 */
@Builder
@Document("notes")
@CompoundIndex(name = "targetType_targetId_createdAt", def = "{ 'targetType': 1, 'targetId': 1, 'createdAt': -1 }")
public record Note(@Id String id, TargetType targetType, String targetId, String staffId, String staffName, String text,
		Instant createdAt) {

	public enum TargetType {
		USER, BUSINESS
	}

}
