package app.dual.dual_license_server.linkedaccount.dto.response;

import java.time.Instant;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

import app.dual.dual_license_server.linkedaccount.LinkedAccount.Type;

@Schema(name = "LinkedAccount", description = "A linked account. A deleted one (tombstone) has only `id`, `version` and `deletedAt`; its other fields are null.")
public record LinkedAccountResponse(
		@Schema(example = "0f8b1c2d-3e4f-4a5b-8c6d-7e8f9a0b1c2d") String id,
		@Schema(example = "Work WhatsApp", nullable = true) String label,
		@Schema(example = "WHATSAPP", nullable = true) Type type,
		@Schema(description = "Phone number or username, decrypted for its owner.", example = "+919876543210", nullable = true) String identifier,
		@Schema(example = "mail.example.com", nullable = true) String domain,
		@Schema(example = "#25D366", nullable = true) String color,
		@Schema(example = "0", nullable = true) Integer order,
		@Schema(example = "3") long version,
		@Schema(example = "2026-12-17T10:00:00Z", nullable = true) Instant createdAt,
		@Schema(example = "2026-12-17T10:00:00Z", nullable = true) Instant updatedAt,
		@Schema(description = "Set when deleted.", example = "2026-12-18T09:00:00Z", nullable = true) Instant deletedAt,
		@Schema(description = "Business members only: the item's workspace (absent for Personal users).", nullable = true) @JsonInclude(JsonInclude.Include.NON_NULL) String workspaceId,
		@Schema(description = "Business members only: over the plan's limit when sent (absent for Personal users and tombstones). `lockedLinkedAccountIds` of the latest sync wins.", nullable = true) @JsonInclude(JsonInclude.Include.NON_NULL) Boolean locked) {

	@Override
	public String toString() {
		return "LinkedAccountResponse[id=" + this.id + ", version=" + this.version + "]";
	}

}
