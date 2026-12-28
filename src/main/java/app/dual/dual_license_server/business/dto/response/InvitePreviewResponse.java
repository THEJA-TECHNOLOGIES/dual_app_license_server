package app.dual.dual_license_server.business.dto.response;

import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;

import app.dual.dual_license_server.business.BusinessRole;

@Schema(name = "InvitePreview", description = "What the join screens show for an invite link.")
public record InvitePreviewResponse(@Schema(example = "Acme Digital") String businessName,
		@Schema(description = "Masked.", example = "r***@acme.example") String email,
		@Schema(example = "ADMIN", nullable = true) BusinessRole businessRole,
		@Schema(example = "Asha Rao", nullable = true) String inviterName,
		@Schema(example = "2026-12-24T10:00:00Z") Instant expiresAt, @Schema(example = "VALID") Status status,
		@Schema(description = "Owner invites only: the name given at onboarding, used when the sign-up sends no `displayName`.", example = "Asha Rao", nullable = true) String inviteeName) {

	public enum Status {
		VALID, EXPIRED, USED
	}

}
