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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.business.dto.request.UpdateWorkspaceRequest;
import app.dual.dual_license_server.business.dto.request.WorkspaceGrantRequest;
import app.dual.dual_license_server.business.dto.request.WorkspaceRequest;
import app.dual.dual_license_server.business.dto.request.WorkspaceRoleRequest;
import app.dual.dual_license_server.business.dto.response.WorkspaceMemberResponse;
import app.dual.dual_license_server.business.dto.response.WorkspaceResponse;
import app.dual.dual_license_server.business.dto.response.WorkspacesResponse;
import app.dual.dual_license_server.common.OpenApiConfig;
import app.dual.dual_license_server.common.ProblemDoc;
import app.dual.dual_license_server.common.security.CurrentPrincipal;
import app.dual.dual_license_server.linkedaccount.LinkedAccount;
import app.dual.dual_license_server.linkedaccount.LinkedAccountService;
import app.dual.dual_license_server.linkedaccount.dto.request.BusinessLinkedAccountRequest;
import app.dual.dual_license_server.linkedaccount.dto.request.UpdateBusinessLinkedAccountRequest;
import app.dual.dual_license_server.linkedaccount.dto.response.BusinessLinkedAccountResponse;

/** Workspaces of the caller's Business, their members and their linked accounts. */
@RestController
@RequestMapping("/v1/business")
@RequiredArgsConstructor
@Tag(name = "Workspaces", description = "Workspaces (a Business's customers), workspace roles and workspace linked accounts. Owners and Admins manage every workspace; a MANAGER only theirs; others get 403 `/problems/business-role-required`. Another Business's workspace is 404 `/problems/workspace-not-found`.")
public class WorkspaceController {

	private final WorkspaceService workspaces;

	private final LinkedAccountService linkedAccounts;

	@Operation(summary = "List workspaces", description = "Owner and Admin: all (archived ones with `archived=true`). MANAGER: the non-archived workspaces they manage.")
	@ApiResponse(responseCode = "200", description = "Workspaces and the Business's workspace usage.")
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/business-role-required` (MEMBER, Billing, not a member).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@GetMapping("/workspaces")
	Mono<WorkspacesResponse> listWorkspaces(@AuthenticationPrincipal CurrentPrincipal principal,
			@Parameter(description = "True for archived workspaces (Owner and Admin).") @RequestParam(defaultValue = "false") boolean archived) {
		return this.workspaces.list(principal.userId(), archived);
	}

	@Operation(summary = "Create a workspace", description = "Owner or Admin, within the plan's workspace limit.")
	@ApiResponse(responseCode = "201", description = "Created.")
	@ApiResponse(responseCode = "400", description = "Invalid body, with field errors (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/business-role-required`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/member-not-found`: `managerUserId` is not a member of this Business.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/plan-limit` (with `limit`), `/problems/workspace-name-taken` or `/problems/invalid-workspace-member` (manager suspended or Billing).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PostMapping("/workspaces")
	@ResponseStatus(HttpStatus.CREATED)
	Mono<WorkspaceResponse> createWorkspace(@AuthenticationPrincipal CurrentPrincipal principal, @Valid @RequestBody WorkspaceRequest body) {
		return this.workspaces.create(principal.userId(), body);
	}

	@Operation(summary = "Get a workspace", description = "Owner, Admin (archived too) or its MANAGERs.")
	@ApiResponse(responseCode = "200", description = "The workspace.")
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/business-role-required`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/workspace-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@GetMapping("/workspaces/{id}")
	Mono<WorkspaceResponse> getWorkspace(@AuthenticationPrincipal CurrentPrincipal principal,
			@Parameter(description = "The workspace id.") @PathVariable String id) {
		return this.workspaces.get(principal.userId(), id);
	}

	@Operation(summary = "Update a workspace", description = "Owner, Admin or its MANAGERs: name, notes, color, allowed types. Narrowing the allowed types keeps existing linked accounts.")
	@ApiResponse(responseCode = "200", description = "The workspace.")
	@ApiResponse(responseCode = "400", description = "Invalid body, with field errors (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/business-role-required`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/workspace-not-found` (also for an archived one).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/workspace-name-taken` or `/problems/plan-limit-locked`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PatchMapping("/workspaces/{id}")
	Mono<WorkspaceResponse> updateWorkspace(@AuthenticationPrincipal CurrentPrincipal principal,
			@Parameter(description = "The workspace id.") @PathVariable String id, @Valid @RequestBody UpdateWorkspaceRequest body) {
		return this.workspaces.update(principal.userId(), id, body);
	}

	@Operation(summary = "Archive a workspace", description = "Owner or Admin. Hides it and its linked accounts from members; restorable for 30 days. Already archived: no change.")
	@ApiResponse(responseCode = "204", description = "Archived.", content = @Content)
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/business-role-required`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/workspace-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PostMapping("/workspaces/{id}/archive")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	Mono<Void> archiveWorkspace(@AuthenticationPrincipal CurrentPrincipal principal,
			@Parameter(description = "The workspace id.") @PathVariable String id) {
		return this.workspaces.archive(principal.userId(), id);
	}

	@Operation(summary = "Restore a workspace", description = "Owner or Admin, within 30 days of archiving and within the workspace limit. Not archived: no change.")
	@ApiResponse(responseCode = "204", description = "Restored.", content = @Content)
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/business-role-required`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/workspace-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/restore-window-passed`, `/problems/plan-limit` (with `limit`) or `/problems/workspace-name-taken`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PostMapping("/workspaces/{id}/restore")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	Mono<Void> restoreWorkspace(@AuthenticationPrincipal CurrentPrincipal principal,
			@Parameter(description = "The workspace id.") @PathVariable String id) {
		return this.workspaces.restore(principal.userId(), id);
	}

	@Operation(summary = "List a workspace's members", description = "Owner, Admin or its MANAGERs: members with a workspace role, plus Owners and Admins (`throughBusinessRole`).")
	@ApiResponse(responseCode = "200", description = "The members.")
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/business-role-required`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/workspace-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@GetMapping("/workspaces/{id}/members")
	Mono<List<WorkspaceMemberResponse>> workspaceMembers(@AuthenticationPrincipal CurrentPrincipal principal,
			@Parameter(description = "The workspace id.") @PathVariable String id) {
		return this.workspaces.members(principal.userId(), id);
	}

	@Operation(summary = "Give or change a workspace role", description = "Owner, Admin or its MANAGERs. The user must be an active member of this Business and not Billing.")
	@ApiResponse(responseCode = "204", description = "Set.", content = @Content)
	@ApiResponse(responseCode = "400", description = "Invalid body, with field errors (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/business-role-required`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/workspace-not-found` or `/problems/member-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/invalid-workspace-member`: suspended or Billing; `/problems/plan-limit-locked`: the workspace is locked.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PutMapping("/workspaces/{id}/members/{userId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	Mono<Void> putWorkspaceMember(@AuthenticationPrincipal CurrentPrincipal principal,
			@Parameter(description = "The workspace id.") @PathVariable String id,
			@Parameter(description = "The member's user id.") @PathVariable String userId, @Valid @RequestBody WorkspaceRoleRequest body) {
		return this.workspaces.putMember(principal.userId(), id, userId, body.role());
	}

	@Operation(summary = "Remove a workspace role", description = "Owner, Admin or its MANAGERs.")
	@ApiResponse(responseCode = "204", description = "Removed.", content = @Content)
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/business-role-required`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/workspace-not-found` or `/problems/member-not-found` (no role in this workspace).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@DeleteMapping("/workspaces/{id}/members/{userId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	Mono<Void> deleteWorkspaceMember(@AuthenticationPrincipal CurrentPrincipal principal,
			@Parameter(description = "The workspace id.") @PathVariable String id,
			@Parameter(description = "The member's user id.") @PathVariable String userId) {
		return this.workspaces.deleteMember(principal.userId(), id, userId);
	}

	@Operation(summary = "Set all of a member's workspace roles", description = "Owner or Admin. Replaces the member's roles in one transaction; workspaces not listed lose access. An empty list removes all.")
	@ApiResponse(responseCode = "204", description = "Set.", content = @Content)
	@ApiResponse(responseCode = "400", description = "An entry without `workspaceId` or `role`, or a workspace listed twice (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/business-role-required`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/member-not-found` or `/problems/workspace-not-found` (also archived).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/invalid-workspace-member`: suspended or Billing; `/problems/plan-limit-locked`: a new or changed role in a locked workspace.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PutMapping("/members/{userId}/workspace-roles")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	Mono<Void> setWorkspaceRoles(@AuthenticationPrincipal CurrentPrincipal principal,
			@Parameter(description = "The member's user id.") @PathVariable String userId, @RequestBody List<WorkspaceGrantRequest> body) {
		return this.workspaces.setRoles(principal.userId(), userId, body);
	}

	@Operation(summary = "List workspace linked accounts", description = "Owner and Admin: all non-archived workspaces; MANAGER: theirs. Identifiers are decrypted.")
	@ApiResponse(responseCode = "200", description = "The linked accounts.")
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/business-role-required`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/workspace-not-found` (`workspaceId` filter).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@GetMapping("/linked-accounts")
	Mono<List<BusinessLinkedAccountResponse>> businessLinkedAccounts(@AuthenticationPrincipal CurrentPrincipal principal,
			@Parameter(description = "Only this workspace.") @RequestParam(required = false) String workspaceId,
			@Parameter(description = "Only this type.") @RequestParam(required = false) LinkedAccount.Type type,
			@Parameter(description = "Only those added by this user id.") @RequestParam(required = false) String addedBy) {
		return this.linkedAccounts.businessList(principal.userId(), workspaceId, type, addedBy);
	}

	@Operation(summary = "Add a linked account to a workspace", description = "Owner, Admin or its MANAGERs (console or Dual App). The server creates the id. The type must be allowed, the workspace within its limit and the identifier new in it.")
	@ApiResponse(responseCode = "201", description = "Created.")
	@ApiResponse(responseCode = "400", description = "Invalid body, with field errors (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/business-role-required`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/workspace-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/type-not-allowed`, `/problems/plan-limit` (with `limit`), `/problems/plan-limit-locked` (the workspace is locked) or `/problems/duplicate-identifier`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "429", description = "`/problems/rate-limited` (with `Retry-After`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PostMapping("/workspaces/{id}/linked-accounts")
	@ResponseStatus(HttpStatus.CREATED)
	Mono<BusinessLinkedAccountResponse> createBusinessLinkedAccount(@AuthenticationPrincipal CurrentPrincipal principal,
			@Parameter(description = "The workspace id.") @PathVariable String id, @Valid @RequestBody BusinessLinkedAccountRequest body) {
		return this.linkedAccounts.businessCreate(principal.userId(), id, body);
	}

	@Operation(summary = "Update a workspace linked account", description = "Owner, Admin or the workspace's MANAGERs: label, color, identifier (duplicates re-checked). Raises the version.")
	@ApiResponse(responseCode = "200", description = "The linked account.")
	@ApiResponse(responseCode = "400", description = "Invalid body, with field errors (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/business-role-required`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/linked-account-not-found` (unknown, deleted, another Business's or in an archived workspace).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/duplicate-identifier` or `/problems/plan-limit-locked`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "429", description = "`/problems/rate-limited` (with `Retry-After`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PatchMapping("/linked-accounts/{id}")
	Mono<BusinessLinkedAccountResponse> updateBusinessLinkedAccount(@AuthenticationPrincipal CurrentPrincipal principal,
			@Parameter(description = "The linked account id.") @PathVariable String id,
			@Valid @RequestBody UpdateBusinessLinkedAccountRequest body) {
		return this.linkedAccounts.businessUpdate(principal.userId(), id, body);
	}

	@Operation(summary = "Delete a workspace linked account", description = "Owner, Admin or the workspace's MANAGERs. Kept as a tombstone (version raised) so members' devices see the delete.")
	@ApiResponse(responseCode = "204", description = "Deleted.", content = @Content)
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/business-role-required`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/linked-account-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "429", description = "`/problems/rate-limited` (with `Retry-After`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@DeleteMapping("/linked-accounts/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	Mono<Void> deleteBusinessLinkedAccount(@AuthenticationPrincipal CurrentPrincipal principal,
			@Parameter(description = "The linked account id.") @PathVariable String id) {
		return this.linkedAccounts.businessDelete(principal.userId(), id);
	}

}
