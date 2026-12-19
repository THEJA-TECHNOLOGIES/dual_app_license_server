package app.dual.dual_license_server.admin;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.admin.dto.request.AdminEmailStartRequest;
import app.dual.dual_license_server.admin.dto.request.AdminEmailVerifyRequest;
import app.dual.dual_license_server.admin.dto.request.AdminTotpRequest;
import app.dual.dual_license_server.admin.dto.response.AdminPendingSignInResponse;
import app.dual.dual_license_server.admin.dto.response.AdminSessionResponse;
import app.dual.dual_license_server.auth.dto.request.RefreshRequest;
import app.dual.dual_license_server.common.OpenApiConfig;
import app.dual.dual_license_server.common.ProblemDoc;
import app.dual.dual_license_server.common.web.ClientAddress;

/** Theja Admin sign-in (public). ID tokens, codes, secrets and refresh tokens are never logged. */
@RestController
@RequestMapping("/admin/v1/auth")
@RequiredArgsConstructor
@Tag(name = "Theja Admin", description = "Theja's internal console for staff (not Dual App users). Admin tokens (`aud: admin`) work only under `/admin/v1`; every write needs a `reason` and is audited.")
public class AdminAuthController {

	private final AdminAuthService auth;

	@Operation(summary = "Staff sign-in: email a code", description = "Always 202 with no body, so it never shows who is staff. A 6-digit code (10 minutes, 5 tries) is emailed only to INVITED or ACTIVE staff in the allowed Google Workspace domain (or the bootstrap Owner email while there is no Owner). Staff codes never work on `/v1`, nor user codes here. Limits: 100 per hour per IP, 5 per hour per email.")
	@ApiResponse(responseCode = "202", description = "Accepted.")
	@ApiResponse(responseCode = "400", description = "Invalid request body (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "429", description = "`/problems/rate-limited` (with `Retry-After`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@PostMapping("/email/start")
	@ResponseStatus(HttpStatus.ACCEPTED)
	Mono<Void> adminEmailStart(@Valid @RequestBody AdminEmailStartRequest body, @ClientAddress String clientIp) {
		return this.auth.emailStart(body.email(), clientIp);
	}

	@Operation(summary = "Staff sign-in: check the email code", description = "Returns a `pendingToken` for the TOTP step (5 minutes, single use); on the first sign-in also a new TOTP secret to enrol. Limit: 200 per hour per IP.")
	@ApiResponse(responseCode = "200", description = "Next step: `TOTP` or `ENROLL`.")
	@ApiResponse(responseCode = "400", description = "Invalid request body (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "`/problems/invalid-code` or `/problems/code-expired`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-not-staff`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "429", description = "`/problems/too-many-attempts` (5 wrong codes) or `/problems/rate-limited` (with `Retry-After`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@PostMapping("/email/verify")
	Mono<AdminPendingSignInResponse> adminEmailVerify(@Valid @RequestBody AdminEmailVerifyRequest body, @ClientAddress String clientIp) {
		return this.auth.emailVerify(body.email(), body.code(), clientIp);
	}

	@Operation(summary = "Staff sign-in: authenticator code", description = "RFC 6238 (6 digits, 30 seconds, one step either side; a step is accepted once). The first good code activates an invited staff member. Five wrong codes end the pending sign-in. Limit: 60 per hour per IP.")
	@ApiResponse(responseCode = "200", description = "Admin tokens and the staff member.")
	@ApiResponse(responseCode = "400", description = "Invalid request body (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "`/problems/invalid-totp` or `/problems/invalid-pending-sign-in` (unknown, used, expired or ended by wrong codes).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-not-staff`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "429", description = "`/problems/rate-limited` (with `Retry-After`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@PostMapping("/totp")
	Mono<AdminSessionResponse> adminTotp(@Valid @RequestBody AdminTotpRequest body, @ClientAddress String clientIp) {
		return this.auth.totp(body.pendingToken(), body.code(), clientIp);
	}

	@Operation(summary = "Refresh the admin token pair", description = "Uses up the refresh token and returns a new pair. The session ends 8 hours after sign-in, after 30 minutes without a refresh, or at logout.")
	@ApiResponse(responseCode = "200", description = "New token pair.")
	@ApiResponse(responseCode = "400", description = "Invalid request body (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "`/problems/admin-session-expired`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "429", description = "`/problems/rate-limited` (with `Retry-After`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@PostMapping("/refresh")
	Mono<AdminSessionResponse> adminRefresh(@Valid @RequestBody RefreshRequest body, @ClientAddress String clientIp) {
		return this.auth.refresh(body.refreshToken(), clientIp);
	}

	@Operation(summary = "Staff logout", description = "Ends the session of this refresh token; its access tokens stop working at once. Unknown tokens are ignored.")
	@ApiResponse(responseCode = "204", description = "Logged out.")
	@ApiResponse(responseCode = "400", description = "Invalid request body (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@PostMapping("/logout")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	Mono<Void> adminLogout(@Valid @RequestBody RefreshRequest body) {
		return this.auth.logout(body.refreshToken());
	}

}
