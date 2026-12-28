package app.dual.dual_license_server.common;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

import app.dual.dual_license_server.device.dto.response.DeviceSummaryResponse;

/**
 * Documentation-only shape of the RFC 9457 problem details every error returns. At runtime the
 * body is a {@code ProblemDetail} built from {@code ErrorCode}; this record exists so the OpenAPI
 * document can describe it.
 */
@Schema(name = "Problem", description = "RFC 9457 problem details. `type` identifies the case; extra fields appear only for the cases named on them.")
public record ProblemDoc(
		@Schema(description = "Problem type URI; `about:blank` for generic 400/401/403/500 errors.", example = "/problems/device-limit") String type,
		@Schema(description = "Short summary of the problem type.", example = "Device limit reached") String title,
		@Schema(description = "HTTP status.", example = "409") int status,
		@Schema(description = "Human-readable explanation of this occurrence.", example = "Your plan allows 1 device(s). Remove one to sign in here.") String detail,
		@Schema(description = "Request path.", example = "/v1/auth/oauth/google") String instance,
		@Schema(description = "`/problems/device-limit` only: devices the plan allows.", example = "1", nullable = true) Integer maxDevices,
		@Schema(description = "`/problems/plan-limit` only: linked accounts the plan allows.", example = "2", nullable = true) Integer limit,
		@Schema(description = "`/problems/not-enough-seats` only: seats still free.", example = "1", nullable = true) Integer freeSeats,
		@Schema(description = "`/problems/not-enough-seats` only: seats these invites need.", example = "2", nullable = true) Integer needed,
		@Schema(description = "`/problems/member-suspended` and `/problems/business-suspended` from sign-in and refresh: why, if given.", example = "Left the company", nullable = true) String reason,
		@Schema(description = "`/problems/device-limit` only: the user's active devices, to pick one to remove.", nullable = true) List<DeviceSummaryResponse> devices,
		@Schema(description = "`/problems/device-limit` only: single-use value (5 minutes) for `POST /v1/auth/complete`.", example = "q3V1c2Vyc2lnbmlu...", nullable = true) String pendingSignIn,
		@Schema(description = "`/problems/account-not-found` from a Google/Apple `SIGN_IN` only: single-use value (10 minutes) for `POST /v1/auth/oauth/sign-up`.", example = "Zk8pQ2v1c2lnbnVw...", nullable = true) String signUpToken,
		@Schema(description = "`/problems/account-not-found` from a Google/Apple `SIGN_IN` only: verified email from the provider ID token, if present.", example = "alex@example.com", nullable = true) String email,
		@Schema(description = "`/problems/account-not-found` from a Google/Apple `SIGN_IN` only: display name from the provider ID token, if present.", example = "Alex Mercer", nullable = true) String displayName,
		@Schema(description = "`/problems/account-not-found` only, when the email has a pending Business invite: sign up to join. `businessName` and `inviteeName` only from a Google/Apple `SIGN_IN`; only `hasName` from `POST /v1/auth/email/start`.", nullable = true) InviteDoc invite,
		@Schema(description = "400 validation errors only: each invalid field and the rule it broke (never the submitted value).", nullable = true) List<FieldErrorDoc> errors) {

	@Schema(name = "InviteHint", description = "The email has a pending Business invite.")
	public record InviteDoc(@Schema(example = "Acme Digital", nullable = true) String businessName,
			@Schema(description = "The name on the invite; left out when it has none.", example = "Asha Rao", nullable = true) String inviteeName,
			@Schema(description = "Whether the invite has a name, so the sign-up needs no `displayName`.", example = "true", nullable = true) Boolean hasName) {
	}

	@Schema(name = "FieldError", description = "An invalid request field.")
	public record FieldErrorDoc(@Schema(example = "email") String field,
			@Schema(example = "must be a well-formed email address") String message) {
	}

}
