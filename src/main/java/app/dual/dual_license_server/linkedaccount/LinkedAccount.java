package app.dual.dual_license_server.linkedaccount;

import java.time.Instant;

import lombok.Builder;
import lombok.With;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * One login inside Dual App (e.g. "Work WhatsApp"), synced so a new device gets the list. {@code id}
 * is the app's UUID, the same on every device. Never holds passwords, cookies, chats or web
 * logins; the phone number or username is stored encrypted. A deleted item stays as a tombstone
 * ({@code deletedAt} set) for 90 days so other devices see the delete. A Business item belongs to
 * a workspace ({@code businessId}, {@code workspaceId}, {@code addedBy}; {@code userId} null) and
 * has {@code identifierHash} for duplicate checks; Personal items leave those null.
 */
@With
@Builder
@Document("linked_accounts")
@CompoundIndex(name = "userId_updatedAt", def = "{ 'userId': 1, 'updatedAt': 1 }")
@CompoundIndex(name = "workspaceId_updatedAt", def = "{ 'workspaceId': 1, 'updatedAt': 1 }")
public record LinkedAccount(@Id String id, String userId, String label, Type type, String identifierEnc, String domain,
		String color, int order, long version, Instant createdAt, Instant updatedAt,
		@Indexed(name = "deletedAt_ttl", expireAfter = "90d") Instant deletedAt, String businessId, String workspaceId,
		String addedBy, String identifierHash) {

	/** A lower-case bare host such as {@code mail.example.com}: no scheme, port, path or query. */
	public static final String HOST_PATTERN = "^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)+$";

	public enum Type {
		WHATSAPP, INSTAGRAM, FACEBOOK, TELEGRAM, CUSTOM
	}

}
