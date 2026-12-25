package app.dual.dual_license_server.admin;

import java.util.List;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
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
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.admin.dto.request.AdminStepUpRequest;
import app.dual.dual_license_server.admin.dto.request.StaffInviteRequest;
import app.dual.dual_license_server.admin.dto.request.StaffUpdateRequest;
import app.dual.dual_license_server.admin.dto.response.StaffResponse;
import app.dual.dual_license_server.common.OpenApiConfig;
import app.dual.dual_license_server.common.ProblemDoc;

/** Theja staff management, OWNER only (each write with a reason, audited). */
@RestController
@RequestMapping("/admin/v1/staff")
@RequiredArgsConstructor
@Tag(name = "Theja Admin")
public class AdminStaffController {

	private final AdminStaffService staff;

	@Operation(summary = "List staff (Theja Admin)", description = "Oldest first, including invited and disabled staff. OWNER.")
	@ApiResponse(responseCode = "200", description = "The staff.")
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: OWNER).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@GetMapping
	Mono<List<StaffResponse>> listStaff(@AuthenticationPrincipal StaffPrincipal principal) {
		return this.staff.list(principal);
	}

	@Operation(summary = "Invite a staff member (Theja Admin)", description = "Creates an INVITED staff member (email in the allowed Google Workspace domain) and emails where to sign in; on their first sign-in they may add an authenticator. Audited `staff.invite`. OWNER.")
	@ApiResponse(responseCode = "201", description = "The invited staff member.")
	@ApiResponse(responseCode = "400", description = "Invalid request (`about:blank`, with `errors` per field), e.g. an email outside the allowed domain or a missing `reason`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: OWNER).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/email-in-use`: already staff.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	Mono<StaffResponse> createStaff(@AuthenticationPrincipal StaffPrincipal principal, @Valid @RequestBody StaffInviteRequest body) {
		return this.staff.invite(principal, body);
	}

	@Operation(summary = "Change a staff member (Theja Admin)", description = "A new `role` and/or `status` (ACTIVE or DISABLED), with a current authenticator code (step-up). Disabling ends their sessions at once. Audited `staff.role-change`, `staff.disable`, `staff.enable`. OWNER.")
	@ApiResponse(responseCode = "200", description = "The staff member.")
	@ApiResponse(responseCode = "400", description = "Invalid request (`about:blank`, with `errors` per field), e.g. a missing or short `reason`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "`/problems/step-up-required`, or a missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: OWNER).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/staff-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/last-owner` (the last active Owner) or `/problems/self-change-not-allowed`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PatchMapping("/{id}")
	Mono<StaffResponse> updateStaff(@AuthenticationPrincipal StaffPrincipal principal, @PathVariable String id,
			@Valid @RequestBody StaffUpdateRequest body) {
		return this.staff.update(principal, id, body);
	}

	@Operation(summary = "Remove a staff member (Theja Admin)", description = "Deletes an INVITED staff member; disables an ACTIVE one (kept for the audit) and ends their sessions. Needs a current authenticator code (step-up). Audited `staff.remove`. OWNER.")
	@ApiResponse(responseCode = "204", description = "Removed.")
	@ApiResponse(responseCode = "400", description = "Invalid request (`about:blank`, with `errors` per field), e.g. a missing or short `reason`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "`/problems/step-up-required`, or a missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: OWNER).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/staff-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/last-owner` or `/problems/self-change-not-allowed`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@DeleteMapping("/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	Mono<Void> removeStaff(@AuthenticationPrincipal StaffPrincipal principal, @PathVariable String id,
			@Valid @RequestBody AdminStepUpRequest body) {
		return this.staff.remove(principal, id, body.reason(), body.totpCode());
	}

	@Operation(summary = "Reset a staff member's authenticator (Theja Admin)", description = "For a lost phone: clears their authenticator, ends all their sessions and emails them. Step-up. Your own is changed in My security. Audited `staff.totp-reset`. OWNER.")
	@ApiResponse(responseCode = "204", description = "Reset.")
	@ApiResponse(responseCode = "400", description = "Invalid request (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "`/problems/step-up-required`, or a missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: OWNER).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/staff-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/self-change-not-allowed`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "429", description = "`/problems/rate-limited` (with `Retry-After`), or `/problems/too-many-attempts` (5 wrong emailed codes).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PostMapping("/{id}/totp/reset")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	Mono<Void> resetStaffTotp(@AuthenticationPrincipal StaffPrincipal principal, @PathVariable String id,
			@Valid @RequestBody AdminStepUpRequest body) {
		return this.staff.resetTotp(principal, id, body.reason(), body.totpCode());
	}

}
