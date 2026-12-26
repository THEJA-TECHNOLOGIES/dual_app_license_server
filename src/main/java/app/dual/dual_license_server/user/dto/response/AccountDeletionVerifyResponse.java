package app.dual.dual_license_server.user.dto.response;

import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "A single-use token that deletes the account, and what will be deleted.")
public record AccountDeletionVerifyResponse(
		@Schema(description = "For `POST /v1/account-deletion/confirm`; works once, for 10 minutes.") String deletionToken,
		Instant expiresAt, AccountDeletionSummaryResponse summary) {

	@Override
	public String toString() {
		return "AccountDeletionVerifyResponse[]";
	}

}
