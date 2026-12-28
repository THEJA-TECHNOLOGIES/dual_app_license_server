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
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.admin.dto.request.AdminComplimentaryRequest;
import app.dual.dual_license_server.admin.dto.request.AdminOnboardBusinessRequest;
import app.dual.dual_license_server.admin.dto.request.AdminPlanRequest;
import app.dual.dual_license_server.admin.dto.request.AdminDeleteBusinessRequest;
import app.dual.dual_license_server.admin.dto.request.AdminReasonRequest;
import app.dual.dual_license_server.admin.dto.request.AdminResendOwnerInviteRequest;
import app.dual.dual_license_server.admin.dto.request.AdminTransferOwnerRequest;
import app.dual.dual_license_server.admin.dto.request.AdminSeatRequest;
import app.dual.dual_license_server.admin.dto.request.AdminUpdateBusinessRequest;
import app.dual.dual_license_server.admin.dto.response.AdminAuditPageResponse;
import app.dual.dual_license_server.admin.dto.response.AdminBusinessDetailResponse;
import app.dual.dual_license_server.admin.dto.response.AdminBusinessPageResponse;
import app.dual.dual_license_server.admin.dto.response.AdminOnboardBusinessResponse;
import app.dual.dual_license_server.admin.dto.response.AdminWorkspaceResponse;
import app.dual.dual_license_server.business.Business;
import app.dual.dual_license_server.business.dto.response.MembersResponse;
import app.dual.dual_license_server.common.OpenApiConfig;
import app.dual.dual_license_server.common.ProblemDoc;

/** Theja Admin Businesses: views for every role; actions by role, each with a reason, audited. */
@RestController
@RequestMapping("/admin/v1/businesses")
@RequiredArgsConstructor
@Tag(name = "Theja Admin")
public class AdminBusinessController {

	private final AdminBusinessService businesses;

	@Operation(summary = "List Businesses (Theja Admin)", description = "Newest first. `q`: name prefix or exact Business id. Owner email, or the pending Owner invite's email masked. Every role.")
	@ApiResponse(responseCode = "200", description = "A page of Businesses and the total.")
	@ApiResponse(responseCode = "400", description = "`page` below 0 or `size` outside 1–100 (`about:blank`, with `errors`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: every role).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@GetMapping
	Mono<AdminBusinessPageResponse> listAdminBusinesses(@AuthenticationPrincipal StaffPrincipal principal,
			@Parameter(description = "Name prefix or Business id.") @RequestParam(required = false) String q,
			@Parameter(description = "Plan code, e.g. `business-plus`.") @RequestParam(required = false) String plan,
			@RequestParam(required = false) Business.Status status,
			@Parameter(description = "`true`: only Businesses whose Owner asked for deletion.") @RequestParam(required = false) Boolean deletionRequested,
			@Parameter(description = "Page, from 0.") @RequestParam(defaultValue = "0") int page,
			@Parameter(description = "Page size, 1 to 100.") @RequestParam(defaultValue = "50") int size) {
		return this.businesses.list(principal, q, plan, status, deletionRequested, page, size);
	}

	@Operation(summary = "Onboard a Business (Theja Admin)", description = "Creates an ACTIVE Business and emails its Owner an invite (7 days). The invite link is never returned. For a paid plan, `seats` is required and at least the plan's minimum (`includedSeats`), else 400. OWNER, SUPPORT. Audited `business.onboard`.")
	@ApiResponse(responseCode = "201", description = "The Business id and when the invite expires.")
	@ApiResponse(responseCode = "400", description = "Invalid request body (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: OWNER, SUPPORT).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/email-is-personal` (the email has a Personal account) or `/problems/email-in-use`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	Mono<AdminOnboardBusinessResponse> onboardAdminBusiness(@AuthenticationPrincipal StaffPrincipal principal,
			@Valid @RequestBody AdminOnboardBusinessRequest body) {
		return this.businesses.onboard(principal, body);
	}

	@Operation(summary = "Get a Business (Theja Admin)", description = "Profile, Owner or pending Owner invite, plan, seats, plan limits, policy, status and counts. Every role.")
	@ApiResponse(responseCode = "200", description = "The Business.")
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: every role).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/business-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@GetMapping("/{id}")
	Mono<AdminBusinessDetailResponse> adminBusiness(@AuthenticationPrincipal StaffPrincipal principal, @PathVariable String id) {
		return this.businesses.detail(principal, id);
	}

	@Operation(summary = "Update a Business profile (Theja Admin)", description = "Company fields; null fields stay as they are. OWNER, SUPPORT. Audited `business.update` with before and after.")
	@ApiResponse(responseCode = "200", description = "The Business.")
	@ApiResponse(responseCode = "400", description = "Invalid request body (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: OWNER, SUPPORT).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/business-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PatchMapping("/{id}")
	Mono<AdminBusinessDetailResponse> updateAdminBusiness(@AuthenticationPrincipal StaffPrincipal principal, @PathVariable String id,
			@Valid @RequestBody AdminUpdateBusinessRequest body) {
		return this.businesses.update(principal, id, body);
	}

	@Operation(summary = "List a Business's members (Theja Admin)", description = "As the Business console lists them, with workspace roles and pending invites. Every role.")
	@ApiResponse(responseCode = "200", description = "Members and pending invites.")
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: every role).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/business-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@GetMapping("/{id}/members")
	Mono<MembersResponse> adminBusinessMembers(@AuthenticationPrincipal StaffPrincipal principal, @PathVariable String id) {
		return this.businesses.members(principal, id);
	}

	@Operation(summary = "List a Business's workspaces (Theja Admin)", description = "Archived ones included. Linked accounts (identifiers masked) only for OWNER and SUPPORT. Every role.")
	@ApiResponse(responseCode = "200", description = "The workspaces.")
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: every role).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/business-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@GetMapping("/{id}/workspaces")
	Mono<List<AdminWorkspaceResponse>> adminBusinessWorkspaces(@AuthenticationPrincipal StaffPrincipal principal, @PathVariable String id) {
		return this.businesses.workspaces(principal, id);
	}

	@Operation(summary = "List a Business's audit events (Theja Admin)", description = "Business and Theja events, newest first. OWNER, SUPPORT, FINANCE.")
	@ApiResponse(responseCode = "200", description = "A page of events and the total.")
	@ApiResponse(responseCode = "400", description = "`page` below 0 or `size` outside 1–100 (`about:blank`, with `errors`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: OWNER, SUPPORT, FINANCE).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/business-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@GetMapping("/{id}/audit")
	Mono<AdminAuditPageResponse> adminBusinessAudit(@AuthenticationPrincipal StaffPrincipal principal, @PathVariable String id,
			@Parameter(description = "Page, from 0.") @RequestParam(defaultValue = "0") int page,
			@Parameter(description = "Page size, 1 to 100.") @RequestParam(defaultValue = "50") int size) {
		return this.businesses.audit(principal, id, page, size);
	}

	@Operation(summary = "Change a Business's plan and seats (Theja Admin)", description = "Seats must be at least those in use and, for a paid plan, its minimum (`includedSeats`): 400 on `seats`. Members' plan changes with the Business, in one transaction. OWNER, FINANCE. Audited `business.plan-change`.")
	@ApiResponse(responseCode = "200", description = "The Business.")
	@ApiResponse(responseCode = "400", description = "Invalid request body (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: OWNER, FINANCE).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/business-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/not-enough-seats` (with `inUse`): a free plan with fewer seats than are in use.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PutMapping("/{id}/plan")
	Mono<AdminBusinessDetailResponse> changeAdminBusinessPlan(@AuthenticationPrincipal StaffPrincipal principal, @PathVariable String id,
			@Valid @RequestBody AdminPlanRequest body) {
		return this.businesses.changePlan(principal, id, body);
	}

	@Operation(summary = "Delete a Business (Theja Admin)", description = "Removes every member (devices wiped and signed out), invites, workspaces and their linked accounts, and keeps the Business as a DELETED tombstone (read-only; invoice and tax fields kept). `confirmName` must be the Business name. Safe to call again after a failure part-way. OWNER, with step-up. Audited `business.delete`.")
	@ApiResponse(responseCode = "204", description = "Deleted.", content = @Content)
	@ApiResponse(responseCode = "400", description = "Invalid request body or `confirmName` not the Business name (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "`/problems/step-up-required`, or a missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: OWNER).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/business-not-found` (also when already deleted).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@DeleteMapping("/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	Mono<Void> deleteAdminBusiness(@AuthenticationPrincipal StaffPrincipal principal, @PathVariable String id,
			@Valid @RequestBody AdminDeleteBusinessRequest body) {
		return this.businesses.delete(principal, id, body.reason(), body.totpCode(), body.confirmName());
	}

	@Operation(summary = "Suspend a Business (Theja Admin)", description = "Its members can't sign in, refresh or use their tokens (403). Devices are not signed out or wiped. OWNER, SUPPORT. Audited `business.suspend`.")
	@ApiResponse(responseCode = "200", description = "The Business.")
	@ApiResponse(responseCode = "400", description = "Invalid request body (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: OWNER, SUPPORT).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/business-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PostMapping("/{id}/suspend")
	Mono<AdminBusinessDetailResponse> suspendAdminBusiness(@AuthenticationPrincipal StaffPrincipal principal, @PathVariable String id,
			@Valid @RequestBody AdminReasonRequest body) {
		return this.businesses.suspend(principal, id, body.reason());
	}

	@Operation(summary = "Resume a Business (Theja Admin)", description = "Back to ACTIVE. OWNER, SUPPORT. Audited `business.resume`.")
	@ApiResponse(responseCode = "200", description = "The Business.")
	@ApiResponse(responseCode = "400", description = "Invalid request body (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: OWNER, SUPPORT).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/business-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PostMapping("/{id}/resume")
	Mono<AdminBusinessDetailResponse> resumeAdminBusiness(@AuthenticationPrincipal StaffPrincipal principal, @PathVariable String id,
			@Valid @RequestBody AdminReasonRequest body) {
		return this.businesses.resume(principal, id, body.reason());
	}

	@Operation(summary = "Transfer a Business's Owner (Theja Admin)", description = "To an ACTIVE Admin or Billing member (a Billing member needs a free seat); the old Owner becomes Admin. OWNER, SUPPORT. Audited `owner.transfer`.")
	@ApiResponse(responseCode = "200", description = "The Business.")
	@ApiResponse(responseCode = "400", description = "Invalid request body (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: OWNER, SUPPORT).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/business-not-found` or `/problems/member-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/owner-not-joined` (resend the Owner invite instead), `/problems/invalid-transfer-target` or `/problems/not-enough-seats`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PostMapping("/{id}/transfer-owner")
	Mono<AdminBusinessDetailResponse> transferAdminBusinessOwner(@AuthenticationPrincipal StaffPrincipal principal, @PathVariable String id,
			@Valid @RequestBody AdminTransferOwnerRequest body) {
		return this.businesses.transferOwner(principal, id, body.userId(), body.reason());
	}

	@Operation(summary = "Give or take a member's seat (Theja Admin)", description = "By the console's rules: giving needs a free seat; taking (Owner and Admins only) signs out their Dual App devices. OWNER, SUPPORT. Audited `member.seat-change`.")
	@ApiResponse(responseCode = "204", description = "Changed, or already so.", content = @Content)
	@ApiResponse(responseCode = "400", description = "Invalid request body (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: OWNER, SUPPORT).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/business-not-found` or `/problems/member-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/not-enough-seats`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PatchMapping("/{id}/members/{userId}/seat")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	Mono<Void> changeAdminBusinessMemberSeat(@AuthenticationPrincipal StaffPrincipal principal, @PathVariable String id,
			@PathVariable String userId, @Valid @RequestBody AdminSeatRequest body) {
		return this.businesses.changeSeat(principal, id, userId, body);
	}

	@Operation(summary = "Resend the Owner invite (Theja Admin)", description = "Only while the Owner hasn't joined. With `ownerEmail` (checked like onboarding), or when no Owner invite is left, a new Owner invite for that email replaces the pending one; otherwise the pending one gets a new link for 7 more days. Emailed; the old link stops working. OWNER, SUPPORT. Audited `owner.invite-resend` with the old and new email masked.")
	@ApiResponse(responseCode = "200", description = "The Business id and the new expiry.")
	@ApiResponse(responseCode = "400", description = "Invalid request body, or no `ownerEmail` when no Owner invite is left (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: OWNER, SUPPORT).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/business-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/owner-already-joined`, `/problems/email-is-personal` or `/problems/email-in-use`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PostMapping("/{id}/resend-owner-invite")
	Mono<AdminOnboardBusinessResponse> resendAdminBusinessOwnerInvite(@AuthenticationPrincipal StaffPrincipal principal,
			@PathVariable String id, @Valid @RequestBody AdminResendOwnerInviteRequest body) {
		return this.businesses.resendOwnerInvite(principal, id, body);
	}

	@Operation(summary = "Grant a complimentary subscription to a Business (Theja Admin)", description = "Grants FIXED, RECURRING or LIFETIME paid Business plan access. Seats (the current ones when not given) at least the plan's minimum (`includedSeats`) and those in use, else 400 on `seats`. Audited `business.complimentary-grant`. OWNER only.")
	@ApiResponse(responseCode = "200", description = "The updated Business detail.")
	@ApiResponse(responseCode = "400", description = "Invalid request (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: OWNER).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/business-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PostMapping("/{id}/complimentary-subscription")
	Mono<AdminBusinessDetailResponse> grantBusinessComplimentary(@AuthenticationPrincipal StaffPrincipal principal,
			@PathVariable String id, @Valid @RequestBody AdminComplimentaryRequest body) {
		return this.businesses.grantComplimentary(principal, id, body);
	}

	@Operation(summary = "Revoke a Business's complimentary subscription (Theja Admin)", description = "Ends the complimentary subscription immediately and recalculates the Business's plan. Audited `business.complimentary-revoke`. OWNER only.")
	@ApiResponse(responseCode = "200", description = "The updated Business detail.")
	@ApiResponse(responseCode = "400", description = "Invalid request (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: OWNER).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/business-not-found` or `/problems/no-subscription`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@DeleteMapping("/{id}/complimentary-subscription")
	Mono<AdminBusinessDetailResponse> revokeBusinessComplimentary(@AuthenticationPrincipal StaffPrincipal principal,
			@PathVariable String id, @Valid @RequestBody AdminReasonRequest body) {
		return this.businesses.revokeComplimentary(principal, id, body.reason());
	}

}
