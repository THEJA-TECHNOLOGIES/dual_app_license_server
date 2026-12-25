package app.dual.dual_license_server.admin;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.admin.dto.request.AdminEmailStartRequest;
import app.dual.dual_license_server.admin.dto.request.AdminEmailVerifyRequest;
import app.dual.dual_license_server.admin.dto.request.AdminSkipTotpRequest;
import app.dual.dual_license_server.admin.dto.request.AdminTotpRequest;
import app.dual.dual_license_server.admin.dto.response.AdminPendingSignInResponse;
import app.dual.dual_license_server.admin.dto.response.AdminSessionResponse;
import app.dual.dual_license_server.common.OpenApiConfig;
import app.dual.dual_license_server.common.ProblemDoc;
import app.dual.dual_license_server.common.exception.ApiException;
import app.dual.dual_license_server.common.exception.ErrorCode;
import app.dual.dual_license_server.common.web.ClientAddress;

/** Theja Admin sign-in (public). ID tokens, codes, secrets and refresh tokens are never logged. */
@RestController
@RequestMapping("/admin/v1/auth")
@RequiredArgsConstructor
@Tag(name = "Theja Admin", description = "Theja's internal console for staff (not Dual App users). Admin tokens (`aud: admin`) work only under `/admin/v1`; every write needs a `reason` and is audited.")
public class AdminAuthController {

	private final AdminAuthService auth;

	private final AdminRefreshCookie cookie;

	@Operation(summary = "Staff sign-in: email a code", description = "Always 202 with no body, so it never shows who is staff. A 6-digit code (10 minutes, 5 tries) is emailed only to INVITED or ACTIVE staff in the allowed Google Workspace domain (or the bootstrap Owner email while there is no Owner). Staff codes never work on `/v1`, nor user codes here. Limits: 100 per hour per IP, 5 per hour per email.")
	@ApiResponse(responseCode = "202", description = "Accepted.")
	@ApiResponse(responseCode = "400", description = "Invalid request body (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "429", description = "`/problems/rate-limited` (with `Retry-After`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@PostMapping("/email/start")
	@ResponseStatus(HttpStatus.ACCEPTED)
	Mono<Void> adminEmailStart(@Valid @RequestBody AdminEmailStartRequest body, @ClientAddress String clientIp) {
		return this.auth.emailStart(body.email(), clientIp);
	}

	@Operation(summary = "Staff sign-in: check the email code", description = "Returns a `pendingToken` for the TOTP step (5 minutes, single use); for staff without an authenticator also a new TOTP secret to enrol, which they may skip (`/admin/v1/auth/skip-totp`) unless `app.admin.require-totp` is on. Limit: 200 per hour per IP.")
	@ApiResponse(responseCode = "200", description = "Next step: `TOTP`, `CHOOSE` or `ENROLL`.")
	@ApiResponse(responseCode = "400", description = "Invalid request body (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "`/problems/invalid-code` or `/problems/code-expired`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-not-staff`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "429", description = "`/problems/too-many-attempts` (5 wrong codes) or `/problems/rate-limited` (with `Retry-After`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@PostMapping("/email/verify")
	Mono<AdminPendingSignInResponse> adminEmailVerify(@Valid @RequestBody AdminEmailVerifyRequest body, @ClientAddress String clientIp) {
		return this.auth.emailVerify(body.email(), body.code(), clientIp);
	}

	@Operation(summary = "Staff sign-in: authenticator code", description = "RFC 6238 (6 digits, 30 seconds, one step either side; a step is accepted once). The first good code activates an invited staff member. Five wrong codes end the pending sign-in. Limit: 60 per hour per IP. On success the refresh token is set only as a cookie (`__Secure-theja_admin_rt`, or `theja_admin_rt` when `app.admin.cookie-secure` is false; HttpOnly, Secure, `SameSite=Strict`, `Path=/admin/v1/auth`, host-only, `Max-Age` up to the session's end 8 hours after sign-in); the body has the access token, kept in memory only.")
	@ApiResponse(responseCode = "200", description = "The access token, its expiry and the staff member; the refresh cookie in `Set-Cookie`.")
	@ApiResponse(responseCode = "400", description = "Invalid request body (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "`/problems/invalid-totp` or `/problems/invalid-pending-sign-in` (unknown, used, expired or ended by wrong codes).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-not-staff`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "429", description = "`/problems/rate-limited` (with `Retry-After`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@PostMapping("/totp")
	Mono<AdminSessionResponse> adminTotp(@Valid @RequestBody AdminTotpRequest body, @ClientAddress String clientIp,
			ServerWebExchange exchange) {
		return this.auth.totp(body.pendingToken(), body.code(), clientIp)
			.map(session -> this.cookie.set(exchange.getResponse(), session));
	}

	@Operation(summary = "Staff sign-in: continue without an authenticator", description = "Starts the session of a `next: CHOOSE` sign-in; an INVITED member becomes ACTIVE. The answer and cookie are those of `/totp`. An authenticator can be added later in My security.")
	@ApiResponse(responseCode = "200", description = "Signed in; the refresh cookie in `Set-Cookie`.")
	@ApiResponse(responseCode = "400", description = "Invalid request (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "`/problems/invalid-pending-sign-in`: unknown, used or expired, or this sign-in needs the authenticator.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/totp-enrolment-required`: Theja requires an authenticator.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "429", description = "`/problems/rate-limited` (with `Retry-After`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@PostMapping("/skip-totp")
	Mono<AdminSessionResponse> adminSkipTotp(@Valid @RequestBody AdminSkipTotpRequest body, @ClientAddress String clientIp,
			ServerWebExchange exchange) {
		return this.auth.skipTotp(body.pendingToken(), clientIp)
			.map(session -> this.cookie.set(exchange.getResponse(), session));
	}

	@Operation(summary = "Email a step-up code", description = "No body. Emails the signed-in staff member a 6-digit code (10 minutes, 5 tries, single use) to send as `totpCode` where a step-up is needed: for staff without an authenticator, and for replacing or removing one. 5 per hour. Every role.")
	@ApiResponse(responseCode = "202", description = "Sent.")
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: every role).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "429", description = "`/problems/rate-limited` (with `Retry-After`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "503", description = "`/problems/email-unavailable`: the email could not be sent.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PostMapping("/step-up/email")
	@ResponseStatus(HttpStatus.ACCEPTED)
	Mono<Void> adminStepUpEmail(@AuthenticationPrincipal StaffPrincipal principal) {
		return this.auth.stepUpEmail(principal);
	}

	@Operation(summary = "Refresh the admin access token", description = "No body: reads the refresh token from the HttpOnly cookie, uses it up and sets a new cookie (`Max-Age` up to the session's end). Call with `credentials: \"include\"`, an `Origin` in the allowed CORS origins and the header `X-Theja-Admin: 1` (it forces a CORS preflight); otherwise 403. The session ends 8 hours after sign-in, after 30 minutes without a refresh, or at logout.")
	@ApiResponse(responseCode = "200", description = "A new access token and its expiry; the new refresh cookie in `Set-Cookie`.")
	@ApiResponse(responseCode = "401", description = "`/problems/admin-session-expired` (no, unknown or ended session); the cookie is cleared.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/forbidden`: no allowed `Origin` or no `X-Theja-Admin: 1`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "429", description = "`/problems/rate-limited` (with `Retry-After`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@PostMapping("/refresh")
	Mono<AdminSessionResponse> adminRefresh(@ClientAddress String clientIp, ServerWebExchange exchange) {
		return this.cookie.read(exchange.getRequest())
			.switchIfEmpty(Mono.error(this.cookie::sessionExpired))
			.flatMap(refreshToken -> this.auth.refresh(refreshToken, clientIp))
			.onErrorMap(error -> ApiException.is(error, ErrorCode.ADMIN_SESSION_EXPIRED), _ -> this.cookie.sessionExpired())
			.map(session -> this.cookie.set(exchange.getResponse(), session));
	}

	@Operation(summary = "Staff logout", description = "No body: ends the session of the refresh cookie (its access tokens stop working at once) and always clears the cookie; no or unknown cookie is still 204. Needs an allowed `Origin` and `X-Theja-Admin: 1`, like refresh.")
	@ApiResponse(responseCode = "204", description = "Logged out; the cookie is cleared (`Max-Age=0`).")
	@ApiResponse(responseCode = "403", description = "`/problems/forbidden`: no allowed `Origin` or no `X-Theja-Admin: 1`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@PostMapping("/logout")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	Mono<Void> adminLogout(ServerWebExchange exchange) {
		return this.cookie.read(exchange.getRequest())
			.flatMap(this.auth::logout)
			.then(Mono.fromRunnable(() -> this.cookie.clear(exchange.getResponse())));
	}

}
