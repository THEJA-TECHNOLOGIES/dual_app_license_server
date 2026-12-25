package app.dual.dual_license_server.linkedaccount;

import java.time.Instant;
import java.util.List;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.common.OpenApiConfig;
import app.dual.dual_license_server.common.ProblemDoc;
import app.dual.dual_license_server.common.security.CurrentPrincipal;
import app.dual.dual_license_server.linkedaccount.dto.request.LinkedAccountOrderRequest;
import app.dual.dual_license_server.linkedaccount.dto.request.LinkedAccountRequest;
import app.dual.dual_license_server.linkedaccount.dto.response.LinkedAccountListResponse;
import app.dual.dual_license_server.linkedaccount.dto.response.LinkedAccountResponse;

@RestController
@RequestMapping("/v1/linked-accounts")
@RequiredArgsConstructor
@Tag(name = "Linked accounts", description = "The user's synced list of logins inside Dual App (label, type, identifier, domain, color, order). Never passwords, cookies or chats. Writes: 600 per hour per user.")
@SecurityRequirement(name = OpenApiConfig.BEARER)
public class LinkedAccountController {

	private final LinkedAccountService linkedAccounts;

	@Operation(summary = "List or sync linked accounts", description = "Without `since`: the live list by `order`, `full: true`. With `since` (the last `serverTime`): everything changed since then, deleted items as tombstones, `full: false`; if `since` is older than 90 days, the live list with `full: true`. Business members get the linked accounts of the workspaces they can use, each with `workspaceId`, plus `workspaces`; the full list when their workspace access changed after `since`.")
	@ApiResponse(responseCode = "200", description = "Items and the `serverTime` for the next sync.")
	@ApiResponse(responseCode = "400", description = "`since` is not an ISO-8601 instant (`about:blank`).",
			content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token, removed device or disabled account (`about:blank`).",
			content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@GetMapping
	Mono<LinkedAccountListResponse> listLinkedAccounts(@AuthenticationPrincipal CurrentPrincipal principal,
			@Parameter(description = "The `serverTime` of the last sync.", example = "2026-12-17T10:00:00Z") @RequestParam(required = false) Instant since) {
		return this.linkedAccounts.list(principal.userId(), since);
	}

	@Operation(summary = "This device uses a linked account", description = "Dual App, Business members: records that the calling device has this workspace login set up, so admins see how many devices use it. Idempotent.")
	@ApiResponse(responseCode = "204", description = "Recorded.", content = @Content)
	@ApiResponse(responseCode = "400", description = "Called from the console (`about:blank`).",
			content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token, removed device or disabled account (`about:blank`).",
			content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/business-role-required`: not a Business member.",
			content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/linked-account-not-found`: unknown, deleted or not in a workspace the caller can use.",
			content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/plan-limit-locked`: the linked account is locked.",
			content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@PutMapping("/{id}/device")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	Mono<Void> markLinkedAccountDevice(@AuthenticationPrincipal CurrentPrincipal principal,
			@Parameter(description = "The linked account id.") @PathVariable String id) {
		return this.linkedAccounts.markDevice(principal.userId(), principal.deviceId(), id, true);
	}

	@Operation(summary = "This device no longer uses a linked account", description = "Dual App, Business members: the opposite of the PUT. Idempotent.")
	@ApiResponse(responseCode = "204", description = "Removed.", content = @Content)
	@ApiResponse(responseCode = "400", description = "Called from the console (`about:blank`).",
			content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token, removed device or disabled account (`about:blank`).",
			content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/business-role-required`: not a Business member.",
			content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/linked-account-not-found`: unknown, deleted or not in a workspace the caller can use.",
			content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@DeleteMapping("/{id}/device")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	Mono<Void> unmarkLinkedAccountDevice(@AuthenticationPrincipal CurrentPrincipal principal,
			@Parameter(description = "The linked account id.") @PathVariable String id) {
		return this.linkedAccounts.markDevice(principal.userId(), principal.deviceId(), id, false);
	}

	@Operation(summary = "Set the order", description = "Sets `order` of the user's own items and raises `version` on each one whose order changed; unknown ids are ignored.")
	@ApiResponse(responseCode = "204", description = "Saved.", content = @Content)
	@ApiResponse(responseCode = "400", description = "Invalid body (`about:blank`).",
			content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token, removed device or disabled account (`about:blank`).",
			content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/personal-only`: Business users (their linked accounts come with workspaces).",
			content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "429", description = "`/problems/rate-limited` (with `Retry-After`).",
			content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@PutMapping("/order")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	Mono<Void> reorderLinkedAccounts(@AuthenticationPrincipal CurrentPrincipal principal,
			@RequestBody @Size(max = 1000) List<@Valid LinkedAccountOrderRequest> body) {
		return this.linkedAccounts.reorder(principal.userId(), body);
	}

	@Operation(summary = "Create or update a linked account", description = "New id: created unless the plan's limit is reached (409). Existing id: updated only if `version` is greater than the stored one; otherwise the stored item is returned unchanged for the app to adopt. A deleted item is returned as its tombstone and stays deleted.")
	@ApiResponse(responseCode = "200", description = "The item as stored now.")
	@ApiResponse(responseCode = "400", description = "Invalid body or id, with field errors (`about:blank`).",
			content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token, removed device or disabled account (`about:blank`).",
			content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/personal-only`: Business users (their linked accounts come with workspaces).",
			content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/linked-account-not-found`: the id belongs to another user.",
			content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/plan-limit` (with `limit`): the plan's linked-account limit is reached.",
			content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "429", description = "`/problems/rate-limited` (with `Retry-After`).",
			content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@PutMapping("/{id}")
	Mono<LinkedAccountResponse> putLinkedAccount(@AuthenticationPrincipal CurrentPrincipal principal,
			@Parameter(description = "The app's UUID for this item.", example = "0f8b1c2d-3e4f-4a5b-8c6d-7e8f9a0b1c2d") @PathVariable String id,
			@Valid @RequestBody LinkedAccountRequest body) {
		return this.linkedAccounts.put(principal.userId(), id, body);
	}

	@Operation(summary = "Delete a linked account", description = "Marks it deleted (other devices see a tombstone for 90 days). Deleting again is a no-op.")
	@ApiResponse(responseCode = "204", description = "Deleted.", content = @Content)
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token, removed device or disabled account (`about:blank`).",
			content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/personal-only`: Business users (their linked accounts come with workspaces).",
			content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/linked-account-not-found`: not an item of this user.",
			content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "429", description = "`/problems/rate-limited` (with `Retry-After`).",
			content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@DeleteMapping("/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	Mono<Void> deleteLinkedAccount(@AuthenticationPrincipal CurrentPrincipal principal,
			@Parameter(description = "The item's id.", example = "0f8b1c2d-3e4f-4a5b-8c6d-7e8f9a0b1c2d") @PathVariable String id) {
		return this.linkedAccounts.delete(principal.userId(), id);
	}

	@Operation(summary = "Delete all linked accounts", description = "Removes every linked account of the user from the server, for when sync is turned off in the app. Local copies are untouched.")
	@ApiResponse(responseCode = "204", description = "Deleted.", content = @Content)
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token, removed device or disabled account (`about:blank`).",
			content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/personal-only`: Business users (their linked accounts come with workspaces).",
			content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "429", description = "`/problems/rate-limited` (with `Retry-After`).",
			content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@DeleteMapping
	@ResponseStatus(HttpStatus.NO_CONTENT)
	Mono<Void> deleteAllLinkedAccounts(@AuthenticationPrincipal CurrentPrincipal principal) {
		return this.linkedAccounts.deleteAll(principal.userId());
	}

}
