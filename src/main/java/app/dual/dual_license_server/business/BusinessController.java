package app.dual.dual_license_server.business;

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

import app.dual.dual_license_server.business.dto.request.ChangeRoleRequest;
import app.dual.dual_license_server.business.dto.request.InviteMembersRequest;
import app.dual.dual_license_server.business.dto.request.ReasonRequest;
import app.dual.dual_license_server.business.dto.request.TransferOwnerRequest;
import app.dual.dual_license_server.business.dto.request.UpdateBusinessRequest;
import app.dual.dual_license_server.business.dto.response.BusinessResponse;
import app.dual.dual_license_server.business.dto.response.InvitePreviewResponse;
import app.dual.dual_license_server.business.dto.response.InviteResultsResponse;
import app.dual.dual_license_server.business.dto.response.MembersResponse;
import app.dual.dual_license_server.common.OpenApiConfig;
import app.dual.dual_license_server.common.ProblemDoc;
import app.dual.dual_license_server.common.security.CurrentPrincipal;

/** The caller's Business: profile, members, roles and invites. The Business always comes from the caller's membership. */
@RestController
@RequestMapping("/v1/business")
@RequiredArgsConstructor
@Tag(name = "Business", description = "The caller's Business (from their membership, never from the URL). Roles are checked on every call: too low is 403 `/problems/business-role-required`; another Business's member or invite is 404.")
public class BusinessController {

	private final BusinessService business;

	@Operation(summary = "Get the Business", description = "Any member: profile, plan, limits (overrides applied), seats, status and the caller's role.")
	@ApiResponse(responseCode = "200", description = "The Business.")
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/business-role-required` (not a member), `/problems/business-suspended` or `/problems/member-suspended`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@GetMapping
	Mono<BusinessResponse> businessProfile(@AuthenticationPrincipal CurrentPrincipal principal) {
		return this.business.profile(principal.userId());
	}

	@Operation(summary = "Update the Business", description = "Owner only: company fields. Plan, seats, status and Owner can't be changed here.")
	@ApiResponse(responseCode = "200", description = "The Business.")
	@ApiResponse(responseCode = "400", description = "Invalid body, with field errors (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/business-role-required`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PatchMapping
	Mono<BusinessResponse> updateBusiness(@AuthenticationPrincipal CurrentPrincipal principal,
			@Valid @RequestBody UpdateBusinessRequest body) {
		return this.business.update(principal.userId(), body);
	}

	@Operation(summary = "List members and pending invites", description = "Owner and Admin: members (name, email, role, status, app devices, last active day, workspace roles) and pending invites. Billing: names and roles only, no invites.")
	@ApiResponse(responseCode = "200", description = "Members and invites.")
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/business-role-required`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@GetMapping("/members")
	Mono<MembersResponse> businessMembers(@AuthenticationPrincipal CurrentPrincipal principal) {
		return this.business.members(principal.userId());
	}

	@Operation(summary = "Change a member's Business role", description = "Owner or Admin. Only the Owner grants or removes ADMIN and BILLING; OWNER only by transfer; Admins can't change the Owner or other Admins. To BILLING frees the seat, removes workspace roles and signs out app devices; from BILLING needs a free seat.")
	@ApiResponse(responseCode = "204", description = "Changed.", content = @Content)
	@ApiResponse(responseCode = "400", description = "`businessRole` is OWNER (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/business-role-required`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/member-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/owner-change-not-allowed`, or `/problems/not-enough-seats` (leaving BILLING with no free seat).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PatchMapping("/members/{userId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	Mono<Void> changeMemberRole(@AuthenticationPrincipal CurrentPrincipal principal,
			@Parameter(description = "The member's user id.") @PathVariable String userId, @Valid @RequestBody ChangeRoleRequest body) {
		return this.business.changeRole(principal.userId(), userId, body);
	}

	@Operation(summary = "Suspend a member", description = "Owner or Admin (never the Owner; Admins not other Admins). Keeps the seat and roles and signs the member out of all devices; sign-in then gives 403 `/problems/member-suspended` with the reason.")
	@ApiResponse(responseCode = "204", description = "Suspended.", content = @Content)
	@ApiResponse(responseCode = "400", description = "`reason` missing (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/business-role-required`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/member-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/owner-change-not-allowed`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PostMapping("/members/{userId}/suspend")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	Mono<Void> suspendMember(@AuthenticationPrincipal CurrentPrincipal principal,
			@Parameter(description = "The member's user id.") @PathVariable String userId, @Valid @RequestBody ReasonRequest body) {
		return this.business.suspend(principal.userId(), userId, body.reason());
	}

	@Operation(summary = "Resume a member", description = "Owner or Admin: lifts a suspension.")
	@ApiResponse(responseCode = "204", description = "Resumed.", content = @Content)
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/business-role-required`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/member-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/owner-change-not-allowed`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PostMapping("/members/{userId}/resume")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	Mono<Void> resumeMember(@AuthenticationPrincipal CurrentPrincipal principal,
			@Parameter(description = "The member's user id.") @PathVariable String userId) {
		return this.business.resume(principal.userId(), userId);
	}

	@Operation(summary = "Remove a member", description = "Owner or Admin (never the Owner; Admins not other Admins). Deletes the membership, signs out all devices and disables the user, freeing the seat. A later invite to the same email re-activates that user on join. `reason` is optional and not stored yet (it goes to the audit log later).")
	@ApiResponse(responseCode = "204", description = "Removed.", content = @Content)
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/business-role-required`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/member-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/owner-change-not-allowed`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PostMapping("/members/{userId}/remove")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	Mono<Void> removeMember(@AuthenticationPrincipal CurrentPrincipal principal,
			@Parameter(description = "The member's user id.") @PathVariable String userId,
			@Valid @RequestBody(required = false) ReasonRequest body) {
		return this.business.remove(principal.userId(), userId);
	}

	@Operation(summary = "Transfer ownership", description = "Owner only: an active Admin or Billing member becomes the Owner and the caller becomes an Admin. A Billing member takes a seat.")
	@ApiResponse(responseCode = "204", description = "Transferred.", content = @Content)
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/business-role-required`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/member-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/invalid-transfer-target`, or `/problems/not-enough-seats` (a Billing member with no free seat).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PostMapping("/transfer-owner")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	Mono<Void> transferOwner(@AuthenticationPrincipal CurrentPrincipal principal, @Valid @RequestBody TransferOwnerRequest body) {
		return this.business.transferOwner(principal.userId(), body.userId());
	}

	@Operation(summary = "Invite members", description = "Owner or Admin; ADMIN and BILLING only by the Owner. Personal emails and existing members are refused per email; the rest are emailed a link valid 7 days (a pending email gets a new link). If the new invites don't fit the free seats nothing is sent. BILLING invites take no seat. `workspaceRoles` are given on join (not for Billing).")
	@ApiResponse(responseCode = "200", description = "The outcome per email.")
	@ApiResponse(responseCode = "400", description = "Invalid body or `businessRole` OWNER (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/business-role-required`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/workspace-not-found`: a `workspaceRoles` workspace is not a non-archived one of this Business.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/not-enough-seats` (with `freeSeats` and `needed`), or `/problems/invalid-workspace-member` (`workspaceRoles` for a Billing invite).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PostMapping("/invites")
	Mono<InviteResultsResponse> inviteMembers(@AuthenticationPrincipal CurrentPrincipal principal,
			@Valid @RequestBody InviteMembersRequest body) {
		return this.business.invite(principal.userId(), body);
	}

	@Operation(summary = "Revoke an invite", description = "Owner or Admin: removes a pending invite, freeing its seat.")
	@ApiResponse(responseCode = "204", description = "Revoked.", content = @Content)
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/business-role-required`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/invite-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@DeleteMapping("/invites/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	Mono<Void> revokeInvite(@AuthenticationPrincipal CurrentPrincipal principal,
			@Parameter(description = "Invite id.") @PathVariable String id) {
		return this.business.revokeInvite(principal.userId(), id);
	}

	@Operation(summary = "Preview an invite", description = "Public, for the join screens: Business name, masked email, role, inviter, expiry and status.")
	@ApiResponse(responseCode = "200", description = "The invite.")
	@ApiResponse(responseCode = "404", description = "`/problems/invite-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@GetMapping("/invites/{token}")
	Mono<InvitePreviewResponse> previewInvite(@Parameter(description = "The token from the invite link.") @PathVariable String token) {
		return this.business.preview(token);
	}

}
