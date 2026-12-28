package app.dual.dual_license_server.business;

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
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.business.dto.request.ChangeRoleRequest;
import app.dual.dual_license_server.business.dto.request.ChangeSeatRequest;
import app.dual.dual_license_server.business.dto.request.DeletionRequestRequest;
import app.dual.dual_license_server.business.dto.request.InviteMembersRequest;
import app.dual.dual_license_server.business.dto.request.PolicyRequest;
import app.dual.dual_license_server.business.dto.request.ReasonRequest;
import app.dual.dual_license_server.business.dto.request.TransferOwnerRequest;
import app.dual.dual_license_server.business.dto.request.UpdateBusinessRequest;
import app.dual.dual_license_server.business.dto.response.BusinessResponse;
import app.dual.dual_license_server.business.dto.response.BusinessStatsResponse;
import app.dual.dual_license_server.business.dto.response.InvitePreviewResponse;
import app.dual.dual_license_server.business.dto.response.InviteResultsResponse;
import app.dual.dual_license_server.business.dto.response.MemberDetailResponse;
import app.dual.dual_license_server.business.dto.response.MemberDeviceResponse;
import app.dual.dual_license_server.business.dto.response.MembersResponse;
import app.dual.dual_license_server.business.dto.response.PendingInviteResponse;
import app.dual.dual_license_server.business.dto.response.PolicyResponse;
import app.dual.dual_license_server.common.OpenApiConfig;
import app.dual.dual_license_server.common.ProblemDoc;
import app.dual.dual_license_server.common.security.CurrentPrincipal;
import app.dual.dual_license_server.common.web.ClientAddress;

/** The caller's Business: profile, members, roles and invites. The Business always comes from the caller's membership. */
@RestController
@RequestMapping("/v1/business")
@RequiredArgsConstructor
@Tag(name = "Business", description = "The caller's Business (from their membership, never from the URL). Roles are checked on every call: too low is 403 `/problems/business-role-required`; another Business's member or invite is 404.")
public class BusinessController {

	private final BusinessService business;

	@Operation(summary = "Get the Business", description = "Any member: profile, plan, limits, seats, status and the caller's role.")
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

	@Operation(summary = "Email a Business deletion code", description = "Owner only. Emails the Owner the 6-digit code (10 minutes, 5 tries) that `POST /v1/business/deletion-request` needs; it works for nothing else. Limits: 5 per hour per email, 100 per hour per IP.")
	@ApiResponse(responseCode = "202", description = "Code sent.", content = @Content)
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/business-role-required`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/deletion-already-requested`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "429", description = "`/problems/rate-limited` (with `Retry-After`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "503", description = "`/problems/email-unavailable`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PostMapping("/deletion-request/code")
	@ResponseStatus(HttpStatus.ACCEPTED)
	Mono<Void> startBusinessDeletionRequest(@AuthenticationPrincipal CurrentPrincipal principal, @ClientAddress String clientIp) {
		return this.business.startDeletionRequest(principal.userId(), clientIp);
	}

	@Operation(summary = "Ask for the Business to be deleted", description = "Owner only, with the emailed code. Records the request (shown as `deletionRequestedAt`), audits `business.deletion-request` and emails Theja support. Theja deletes the Business; nothing is removed yet.")
	@ApiResponse(responseCode = "204", description = "Requested.", content = @Content)
	@ApiResponse(responseCode = "400", description = "Invalid body, with field errors (`about:blank`): `reason` 5 to 500 characters, `code` required.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "`/problems/invalid-code`, `/problems/code-expired`, or a missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/business-role-required`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/deletion-already-requested` (the code stays unused).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "429", description = "`/problems/too-many-attempts` (5 wrong codes).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PostMapping("/deletion-request")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	Mono<Void> requestBusinessDeletion(@AuthenticationPrincipal CurrentPrincipal principal,
			@Valid @RequestBody DeletionRequestRequest body) {
		return this.business.requestDeletion(principal.userId(), body.reason(), body.code());
	}

	@Operation(summary = "Cancel the Business deletion request", description = "Owner only. Clears the pending request, audits `business.deletion-cancel` and emails Theja support.")
	@ApiResponse(responseCode = "204", description = "Cancelled.", content = @Content)
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/business-role-required`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/no-deletion-request` (nothing pending).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@DeleteMapping("/deletion-request")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	Mono<Void> cancelBusinessDeletionRequest(@AuthenticationPrincipal CurrentPrincipal principal) {
		return this.business.cancelDeletionRequest(principal.userId());
	}

	@Operation(summary = "Get dashboard numbers", description = "Owner or Admin: seats, workspaces, linked accounts, active members (today, last 7 days, per day for 30 days; IST days), signed-in Dual App devices and per-workspace usage. Computed live.")
	@ApiResponse(responseCode = "200", description = "The numbers.")
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/business-role-required`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@GetMapping("/stats")
	Mono<BusinessStatsResponse> businessStats(@AuthenticationPrincipal CurrentPrincipal principal) {
		return this.business.stats(principal.userId());
	}

	@Operation(summary = "Get the policy", description = "Owner or Admin: lock required, allowed linked account types, devices per member.")
	@ApiResponse(responseCode = "200", description = "The policy (defaults when never set).")
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/business-role-required`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@GetMapping("/policy")
	Mono<PolicyResponse> businessPolicy(@AuthenticationPrincipal CurrentPrincipal principal) {
		return this.business.policy(principal.userId());
	}

	@Operation(summary = "Replace the policy", description = "Owner or Admin. `maxDevicesPerMember` must be 1 or more and within the plan's device limit. `requireLock: true` needs a plan with App Lock, else 400 on `requireLock`. Narrowing the policy blocks only new linked accounts and new devices: nothing is deleted and nobody is signed out.")
	@ApiResponse(responseCode = "200", description = "The policy.")
	@ApiResponse(responseCode = "400", description = "Invalid body, with field errors (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/business-role-required`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PutMapping("/policy")
	Mono<PolicyResponse> updatePolicy(@AuthenticationPrincipal CurrentPrincipal principal, @Valid @RequestBody PolicyRequest body) {
		return this.business.updatePolicy(principal.userId(), body);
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

	@Operation(summary = "Give or take a member's seat", description = "Owner only, for themself too. A member without a seat uses only the console. Giving needs a free seat; taking (Owner and Admins only) signs out their Dual App devices. Billing members never have one.")
	@ApiResponse(responseCode = "204", description = "Changed, or already so.", content = @Content)
	@ApiResponse(responseCode = "400", description = "Field error on `usesSeat` (`about:blank`): a Billing member can't have a seat; a plain member can't be without one.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/business-role-required`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/member-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/not-enough-seats`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PatchMapping("/members/{userId}/seat")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	Mono<Void> changeMemberSeat(@AuthenticationPrincipal CurrentPrincipal principal,
			@Parameter(description = "The member's user id.") @PathVariable String userId, @Valid @RequestBody ChangeSeatRequest body) {
		return this.business.changeSeat(principal.userId(), userId, body.usesSeat());
	}

	@Operation(summary = "Get a member", description = "Owner or Admin: profile, roles in non-archived workspaces, Dual App devices (a wiped device is listed until it receives the wipe) and the device limit that applies.")
	@ApiResponse(responseCode = "200", description = "The member.")
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/business-role-required`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/member-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@GetMapping("/members/{userId}")
	Mono<MemberDetailResponse> businessMember(@AuthenticationPrincipal CurrentPrincipal principal,
			@Parameter(description = "The member's user id.") @PathVariable String userId) {
		return this.business.member(principal.userId(), userId);
	}

	@Operation(summary = "Sign a member out of one device", description = "Owner or Admin (never the Owner, except the Owner themself; Admins not other Admins). Same as the member removing the device.")
	@ApiResponse(responseCode = "204", description = "Signed out.", content = @Content)
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/business-role-required`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/member-not-found` or `/problems/device-not-found` (not an active device of that member).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/owner-change-not-allowed`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PostMapping("/members/{userId}/devices/{deviceId}/sign-out")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	Mono<Void> signOutMemberDevice(@AuthenticationPrincipal CurrentPrincipal principal,
			@Parameter(description = "The member's user id.") @PathVariable String userId,
			@Parameter(description = "The device id.") @PathVariable String deviceId) {
		return this.business.signOutDevice(principal.userId(), userId, deviceId);
	}

	@Operation(summary = "Sign a member out of all devices", description = "Owner or Admin (never the Owner, except the Owner themself; Admins not other Admins). Signs out every Dual App device; console sessions stay.")
	@ApiResponse(responseCode = "204", description = "Signed out.", content = @Content)
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/business-role-required`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/member-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/owner-change-not-allowed`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PostMapping("/members/{userId}/sign-out-all")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	Mono<Void> signOutMemberEverywhere(@AuthenticationPrincipal CurrentPrincipal principal,
			@Parameter(description = "The member's user id.") @PathVariable String userId) {
		return this.business.signOutAll(principal.userId(), userId);
	}

	@Operation(summary = "Wipe a member's devices", description = "Owner or Admin (never the Owner, except the Owner themself; Admins not other Admins). Marks each Dual App device for wiping and signs it out; on its next refresh the app gets 403 `/problems/device-wiped` and deletes this Business's data. The member stays and may sign in again.")
	@ApiResponse(responseCode = "200", description = "The wiped devices.")
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/business-role-required`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/member-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/owner-change-not-allowed`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PostMapping("/members/{userId}/wipe")
	Mono<List<MemberDeviceResponse>> wipeMember(@AuthenticationPrincipal CurrentPrincipal principal,
			@Parameter(description = "The member's user id.") @PathVariable String userId) {
		return this.business.wipe(principal.userId(), userId);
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

	@Operation(summary = "Remove a member", description = "Owner or Admin (never the Owner; Admins not other Admins). Deletes the membership, wipes the Dual App devices, signs out all devices and disables the user, freeing the seat. A later invite to the same email re-activates that user on join. `reason` is optional and goes to the audit log.")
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
		return this.business.remove(principal.userId(), userId, (body == null) ? null : body.reason());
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
	@ApiResponse(responseCode = "409", description = "`/problems/not-enough-seats` (with `freeSeats` and `needed`), or `/problems/invalid-workspace-member` (`workspaceRoles` for a Billing invite), or `/problems/plan-limit-locked` (`workspaceRoles` in a locked workspace).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PostMapping("/invites")
	Mono<InviteResultsResponse> inviteMembers(@AuthenticationPrincipal CurrentPrincipal principal,
			@Valid @RequestBody InviteMembersRequest body) {
		return this.business.invite(principal.userId(), body);
	}

	@Operation(summary = "Resend an invite", description = "Owner or Admin (only the Owner for an invite with a Business role): emails a new link for 7 more days, keeping the Business role and workspace roles. The old link stops working. Audited `invite.send`.")
	@ApiResponse(responseCode = "200", description = "The invite with its new expiry.")
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/business-role-required`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/invite-not-found`: not pending in this Business.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/email-is-personal` or `/problems/email-in-use` (the email got an account since), or `/problems/plan-limit-locked` (a workspace over the plan's limits).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PostMapping("/invites/{id}/resend")
	Mono<PendingInviteResponse> resendInvite(@AuthenticationPrincipal CurrentPrincipal principal,
			@Parameter(description = "Invite id.") @PathVariable String id) {
		return this.business.resendInvite(principal.userId(), id);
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
