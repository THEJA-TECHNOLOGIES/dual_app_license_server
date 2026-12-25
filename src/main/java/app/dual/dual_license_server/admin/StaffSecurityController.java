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
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.admin.dto.request.StaffTotpCodeRequest;
import app.dual.dual_license_server.admin.dto.request.StaffTotpConfirmRequest;
import app.dual.dual_license_server.admin.dto.response.StaffSecurityResponse;
import app.dual.dual_license_server.admin.dto.response.StaffTotpSetupResponse;
import app.dual.dual_license_server.common.OpenApiConfig;
import app.dual.dual_license_server.common.ProblemDoc;

/** My security: the signed-in staff member's authenticator and sessions. */
@RestController
@RequestMapping("/admin/v1/me")
@RequiredArgsConstructor
@Tag(name = "Theja Admin")
public class StaffSecurityController {

	private final StaffSecurityService security;

	@Operation(summary = "My security (Theja Admin)", description = "Whether the caller has an authenticator, since when, and their sessions that still work. Every role.")
	@ApiResponse(responseCode = "200", description = "The security view.")
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: every role).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@GetMapping("/security")
	Mono<StaffSecurityResponse> staffSecurity(@AuthenticationPrincipal StaffPrincipal principal) {
		return this.security.security(principal);
	}

	@Operation(summary = "Add or replace my authenticator: start (Theja Admin)", description = "Returns a new secret, valid for 5 minutes and not active until `/confirm`; the current authenticator keeps working. Step-up with the current authenticator code or an emailed code (`/admin/v1/auth/step-up/email`). Every role.")
	@ApiResponse(responseCode = "200", description = "The new secret.")
	@ApiResponse(responseCode = "400", description = "Invalid request (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "`/problems/step-up-required`, or a missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: every role).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "429", description = "`/problems/rate-limited` (with `Retry-After`), or `/problems/too-many-attempts` (5 wrong emailed codes).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PostMapping("/totp/start")
	Mono<StaffTotpSetupResponse> startStaffTotp(@AuthenticationPrincipal StaffPrincipal principal,
			@Valid @RequestBody StaffTotpCodeRequest body) {
		return this.security.startTotp(principal, body.totpCode());
	}

	@Operation(summary = "Add or replace my authenticator: confirm (Theja Admin)", description = "A code from the new authenticator makes it the active one; the old one stops working. Audited `staff.totp-enrol` or `staff.totp-replace`. Every role.")
	@ApiResponse(responseCode = "204", description = "The new authenticator is active.")
	@ApiResponse(responseCode = "400", description = "Invalid request (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "`/problems/invalid-totp` (wrong code; the fifth ends the setup), `/problems/invalid-pending-sign-in` (no setup, or it expired: start again), or a missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: every role).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PostMapping("/totp/confirm")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	Mono<Void> confirmStaffTotp(@AuthenticationPrincipal StaffPrincipal principal, @Valid @RequestBody StaffTotpConfirmRequest body) {
		return this.security.confirmTotp(principal, body.code());
	}

	@Operation(summary = "Remove my authenticator (Theja Admin)", description = "Step-up with the authenticator code or an emailed code. Without an authenticator nothing happens. Audited `staff.totp-remove`. Every role.")
	@ApiResponse(responseCode = "204", description = "No authenticator any more.")
	@ApiResponse(responseCode = "400", description = "Invalid request (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "`/problems/step-up-required`, or a missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: every role).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/totp-required`: Theja requires an authenticator.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "429", description = "`/problems/rate-limited` (with `Retry-After`), or `/problems/too-many-attempts` (5 wrong emailed codes).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@DeleteMapping("/totp")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	Mono<Void> removeStaffTotp(@AuthenticationPrincipal StaffPrincipal principal, @Valid @RequestBody StaffTotpCodeRequest body) {
		return this.security.removeTotp(principal, body.totpCode());
	}

}
