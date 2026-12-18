package app.dual.dual_license_server.admin.dto.response;

import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;

import app.dual.dual_license_server.linkedaccount.LinkedAccount;

@Schema(description = "A linked account the user has (their own, or a workspace's they can use). The identifier is masked; reveal it with a reason and a code.")
public record AdminLinkedAccountResponse(String id, String label, LinkedAccount.Type type, @Schema(nullable = true) String domain,
		@Schema(example = "+91 ••••• ••118", nullable = true) String identifierMasked,
		@Schema(nullable = true) String workspaceId, @Schema(nullable = true) String workspaceName,
		@Schema(nullable = true) String businessName, Instant createdAt, boolean deleted) {
}
