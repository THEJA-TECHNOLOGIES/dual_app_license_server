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
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.admin.dto.request.AdminComplimentaryRequest;
import app.dual.dual_license_server.admin.dto.request.AdminReasonRequest;
import app.dual.dual_license_server.admin.dto.request.AdminStepUpRequest;
import app.dual.dual_license_server.admin.dto.response.AdminActivityDayResponse;
import app.dual.dual_license_server.admin.dto.response.AdminDeviceResponse;
import app.dual.dual_license_server.admin.dto.response.AdminLicenseResponse;
import app.dual.dual_license_server.admin.dto.response.AdminLinkedAccountResponse;
import app.dual.dual_license_server.admin.dto.response.AdminUserDetailResponse;
import app.dual.dual_license_server.admin.dto.response.AdminUserPageResponse;
import app.dual.dual_license_server.admin.dto.response.AdminUserResponse;
import app.dual.dual_license_server.admin.dto.response.RevealResponse;
import app.dual.dual_license_server.common.OpenApiConfig;
import app.dual.dual_license_server.common.ProblemDoc;
import app.dual.dual_license_server.user.User;

/** Theja Admin user support: views for every role, actions for OWNER and SUPPORT (each with a reason, audited). */
@RestController
@RequestMapping("/admin/v1")
@RequiredArgsConstructor
@Tag(name = "Theja Admin")
public class AdminUserController {

	private final AdminUserService users;

	@Operation(summary = "List users (Theja Admin)", description = "Newest first. `q`: email prefix or exact user id. Every role.")
	@ApiResponse(responseCode = "200", description = "A page of users and the total.")
	@ApiResponse(responseCode = "400", description = "`page` below 0 or `size` outside 1–100 (`about:blank`, with `errors`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: every role).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@GetMapping("/users")
	Mono<AdminUserPageResponse> listAdminUsers(@AuthenticationPrincipal StaffPrincipal principal,
			@Parameter(description = "Email prefix or user id.") @RequestParam(required = false) String q,
			@RequestParam(required = false) User.Edition edition,
			@Parameter(description = "Plan code, e.g. `pro` or `business-plus`.") @RequestParam(required = false) String plan,
			@RequestParam(required = false) User.Status status,
			@Parameter(description = "Page, from 0.") @RequestParam(defaultValue = "0") int page,
			@Parameter(description = "Page size, 1 to 100.") @RequestParam(defaultValue = "50") int size) {
		return this.users.list(principal, q, edition, plan, status, page, size);
	}

	@Operation(summary = "Get a user (Theja Admin)", description = "The list fields, sign-in providers (never their subject) and Business membership. Every role.")
	@ApiResponse(responseCode = "200", description = "The user.")
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: every role).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/user-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@GetMapping("/users/{id}")
	Mono<AdminUserDetailResponse> adminUser(@AuthenticationPrincipal StaffPrincipal principal, @PathVariable String id) {
		return this.users.detail(principal, id);
	}

	@Operation(summary = "List a user's devices (Theja Admin)", description = "Every device, newest first, including signed-out ones and remote-wipe state. Every role.")
	@ApiResponse(responseCode = "200", description = "The devices.")
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: every role).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/user-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@GetMapping("/users/{id}/devices")
	Mono<List<AdminDeviceResponse>> adminUserDevices(@AuthenticationPrincipal StaffPrincipal principal, @PathVariable String id) {
		return this.users.devices(principal, id);
	}

	@Operation(summary = "List a user's linked accounts (Theja Admin)", description = "The user's own and, for a Business member, their workspaces'; deleted ones included. Identifiers masked: a phone keeps its country code and last 3 digits, anything else its first 2 characters. OWNER and SUPPORT.")
	@ApiResponse(responseCode = "200", description = "The linked accounts.")
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: OWNER, SUPPORT).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/user-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@GetMapping("/users/{id}/linked-accounts")
	Mono<List<AdminLinkedAccountResponse>> adminUserLinkedAccounts(@AuthenticationPrincipal StaffPrincipal principal,
			@PathVariable String id) {
		return this.users.linkedAccounts(principal, id);
	}

	@Operation(summary = "Reveal a linked account's identifier (Theja Admin)", description = "Returns the full phone number or username once, with a reason and a current authenticator code (step-up). Audited as `identifier.reveal` with the label, never the identifier. Limit: 20 per hour per staff member. OWNER and SUPPORT.")
	@ApiResponse(responseCode = "200", description = "The identifier.")
	@ApiResponse(responseCode = "400", description = "Invalid request (`about:blank`, with `errors` per field), e.g. a missing or short `reason`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "`/problems/step-up-required` (missing or wrong code), or a missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: OWNER, SUPPORT).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/linked-account-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "429", description = "`/problems/rate-limited` (with `Retry-After`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PostMapping("/linked-accounts/{id}/reveal")
	Mono<RevealResponse> revealIdentifier(@AuthenticationPrincipal StaffPrincipal principal, @PathVariable String id,
			@Valid @RequestBody AdminStepUpRequest body) {
		return this.users.reveal(principal, id, body.reason(), body.totpCode());
	}

	@Operation(summary = "List a user's licenses (Theja Admin)", description = "The 50 most recent, newest first. Every role.")
	@ApiResponse(responseCode = "200", description = "The licenses.")
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: every role).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/user-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@GetMapping("/users/{id}/licenses")
	Mono<List<AdminLicenseResponse>> adminUserLicenses(@AuthenticationPrincipal StaffPrincipal principal, @PathVariable String id) {
		return this.users.licenses(principal, id);
	}

	@Operation(summary = "List a user's activity days (Theja Admin)", description = "The last 90 days (IST) the user signed in or refreshed, newest first. Every role.")
	@ApiResponse(responseCode = "200", description = "The days.")
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: every role).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/user-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@GetMapping("/users/{id}/activity")
	Mono<List<AdminActivityDayResponse>> adminUserActivity(@AuthenticationPrincipal StaffPrincipal principal, @PathVariable String id) {
		return this.users.activity(principal, id);
	}

	@Operation(summary = "Disable a user (Theja Admin)", description = "Status DISABLED and every device signed out; their sign-in and refresh then answer 403 `/problems/account-disabled`. A Business Owner can't be disabled (transfer first). Audited `user.disable`. OWNER and SUPPORT.")
	@ApiResponse(responseCode = "200", description = "The user.")
	@ApiResponse(responseCode = "400", description = "Invalid request (`about:blank`, with `errors` per field), e.g. a missing or short `reason`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: OWNER, SUPPORT).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/user-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/owner-change-not-allowed`: the user owns a Business.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PostMapping("/users/{id}/disable")
	Mono<AdminUserResponse> disableUser(@AuthenticationPrincipal StaffPrincipal principal, @PathVariable String id,
			@Valid @RequestBody AdminReasonRequest body) {
		return this.users.disable(principal, id, body.reason());
	}

	@Operation(summary = "Enable a user (Theja Admin)", description = "Status ACTIVE. Audited `user.enable`. OWNER and SUPPORT.")
	@ApiResponse(responseCode = "200", description = "The user.")
	@ApiResponse(responseCode = "400", description = "Invalid request (`about:blank`, with `errors` per field), e.g. a missing or short `reason`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: OWNER, SUPPORT).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/user-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PostMapping("/users/{id}/enable")
	Mono<AdminUserResponse> enableUser(@AuthenticationPrincipal StaffPrincipal principal, @PathVariable String id,
			@Valid @RequestBody AdminReasonRequest body) {
		return this.users.enable(principal, id, body.reason());
	}

	@Operation(summary = "Sign a user out everywhere (Theja Admin)", description = "Signs out every Dual App device; Business console sessions stay. Audited `user.sign-out-all`. OWNER and SUPPORT.")
	@ApiResponse(responseCode = "204", description = "Signed out.")
	@ApiResponse(responseCode = "400", description = "Invalid request (`about:blank`, with `errors` per field), e.g. a missing or short `reason`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: OWNER, SUPPORT).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/user-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PostMapping("/users/{id}/sign-out-all")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	Mono<Void> adminSignOutUser(@AuthenticationPrincipal StaffPrincipal principal, @PathVariable String id,
			@Valid @RequestBody AdminReasonRequest body) {
		return this.users.signOutAll(principal, id, body.reason());
	}

	@Operation(summary = "Delete a user (Theja Admin)", description = "The same deletion as the user's own: a Business member leaves their Business, devices are signed out, Personal data is removed and the user stays as a DELETED tombstone. A Business Owner must transfer first. Needs a current authenticator code. Audited `user.delete` with the email masked. OWNER only.")
	@ApiResponse(responseCode = "204", description = "Deleted.")
	@ApiResponse(responseCode = "400", description = "Invalid request (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "`/problems/step-up-required`, or a missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: OWNER).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/user-not-found` (also an already deleted user).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/owner-must-transfer`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@DeleteMapping("/users/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	Mono<Void> deleteAdminUser(@AuthenticationPrincipal StaffPrincipal principal, @PathVariable String id,
			@Valid @RequestBody AdminStepUpRequest body) {
		return this.users.delete(principal, id, body.reason(), body.totpCode());
	}

	@Operation(summary = "Reset console 2-step sign-in (Theja Admin)", description = "Turns off the user's console 2-step sign-in and removes the secret, for someone who lost their authenticator. Audited `user.console-2fa-reset`. OWNER and SUPPORT.")
	@ApiResponse(responseCode = "204", description = "Reset.")
	@ApiResponse(responseCode = "400", description = "Invalid request (`about:blank`, with `errors` per field), e.g. a missing or short `reason`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: OWNER, SUPPORT).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/user-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PostMapping("/users/{id}/console-2fa/reset")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	Mono<Void> resetAdminUserConsoleTwoStep(@AuthenticationPrincipal StaffPrincipal principal, @PathVariable String id,
			@Valid @RequestBody AdminReasonRequest body) {
		return this.users.resetConsoleTwoStep(principal, id, body.reason());
	}

	@Operation(summary = "Remove a user's device (Theja Admin)", description = "Signs out one active device and frees its slot. Audited `user.device-remove`. OWNER and SUPPORT.")
	@ApiResponse(responseCode = "204", description = "Removed.")
	@ApiResponse(responseCode = "400", description = "Invalid request (`about:blank`, with `errors` per field), e.g. a missing or short `reason`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: OWNER, SUPPORT).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/user-not-found` or `/problems/device-not-found` (not an active device of this user).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@DeleteMapping("/users/{id}/devices/{deviceId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	Mono<Void> removeUserDevice(@AuthenticationPrincipal StaffPrincipal principal, @PathVariable String id,
			@PathVariable String deviceId, @Valid @RequestBody AdminReasonRequest body) {
		return this.users.removeDevice(principal, id, deviceId, body.reason());
	}

	@Operation(summary = "Grant a complimentary subscription to a Personal user (Theja Admin)", description = "Grants FIXED, RECURRING or LIFETIME paid plan access. Audited `user.complimentary-grant`. OWNER only.")
	@ApiResponse(responseCode = "200", description = "The updated user detail.")
	@ApiResponse(responseCode = "400", description = "Invalid request (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: OWNER) or `/problems/personal-only`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/user-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PostMapping("/users/{id}/complimentary-subscription")
	Mono<AdminUserDetailResponse> grantUserComplimentary(@AuthenticationPrincipal StaffPrincipal principal,
			@PathVariable String id, @Valid @RequestBody AdminComplimentaryRequest body) {
		return this.users.grantComplimentary(principal, id, body);
	}

	@Operation(summary = "Revoke a user's complimentary subscription (Theja Admin)", description = "Ends the complimentary subscription immediately and recalculates the user's plan. Audited `user.complimentary-revoke`. OWNER only.")
	@ApiResponse(responseCode = "200", description = "The updated user detail.")
	@ApiResponse(responseCode = "400", description = "Invalid request (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: OWNER).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/user-not-found` or `/problems/no-subscription`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@DeleteMapping("/users/{id}/complimentary-subscription")
	Mono<AdminUserDetailResponse> revokeUserComplimentary(@AuthenticationPrincipal StaffPrincipal principal,
			@PathVariable String id, @Valid @RequestBody AdminReasonRequest body) {
		return this.users.revokeComplimentary(principal, id, body.reason());
	}

}
