package app.dual.dual_license_server.linkedaccount.dto.response;

import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;

import app.dual.dual_license_server.linkedaccount.LinkedAccount.Type;

@Schema(name = "BusinessLinkedAccount", description = "A linked account of a workspace, for the console and managers.")
public record BusinessLinkedAccountResponse(@Schema(example = "0f8b1c2d-3e4f-4a5b-8c6d-7e8f9a0b1c2d") String id,
		@Schema(example = "Bakery WhatsApp") String label,
		@Schema(example = "WHATSAPP") Type type,
		@Schema(description = "Phone number or username, decrypted.", example = "+919876543210", nullable = true) String identifier,
		@Schema(example = "mail.example.com", nullable = true) String domain,
		@Schema(example = "#25D366", nullable = true) String color,
		@Schema(example = "01936f3a-7b2c-7d4e-9f10-2a3b4c5d6e7f") String workspaceId,
		@Schema(example = "Sunrise Bakery") String workspaceName,
		@Schema(description = "User id of who added it.", example = "01936f3a-7b2c-7d4e-9f10-2a3b4c5d6e7f") String addedBy,
		@Schema(example = "Asha Rao", nullable = true) String addedByName,
		@Schema(example = "1") long version,
		@Schema(example = "2026-12-17T10:00:00Z") Instant createdAt,
		@Schema(example = "2026-12-17T10:00:00Z") Instant updatedAt,
		@Schema(description = "Devices with this login set up in Dual App.", example = "2") long devicesUsing,
		@Schema(description = "Over the plan's limit, or in a locked workspace: it can be viewed and deleted, but not changed.", example = "false") boolean locked) {

	@Override
	public String toString() {
		return "BusinessLinkedAccountResponse[id=" + this.id + ", version=" + this.version + "]";
	}

}
