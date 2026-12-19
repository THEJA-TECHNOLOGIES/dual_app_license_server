package app.dual.dual_license_server.admin;

import java.util.List;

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
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.admin.dto.request.NoteRequest;
import app.dual.dual_license_server.admin.dto.response.NoteResponse;
import app.dual.dual_license_server.common.OpenApiConfig;
import app.dual.dual_license_server.common.ProblemDoc;

/** Theja Admin internal notes on users and Businesses. */
@RestController
@RequestMapping("/admin/v1")
@RequiredArgsConstructor
@Tag(name = "Theja Admin")
public class AdminNoteController {

	private final NoteService notes;

	@Operation(summary = "List notes on a user (Theja Admin)", description = "Newest first, the latest 200. Every role.")
	@ApiResponse(responseCode = "200", description = "The notes.")
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: every role).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/user-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@GetMapping("/users/{id}/notes")
	Mono<List<NoteResponse>> listUserNotes(@AuthenticationPrincipal StaffPrincipal principal, @PathVariable String id) {
		return this.notes.list(principal, Note.TargetType.USER, id);
	}

	@Operation(summary = "Add a note on a user (Theja Admin)", description = "Internal; can't be edited or deleted; no reason needed. OWNER, SUPPORT, FINANCE.")
	@ApiResponse(responseCode = "201", description = "The note.")
	@ApiResponse(responseCode = "400", description = "Invalid request body (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: OWNER, SUPPORT, FINANCE).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/user-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PostMapping("/users/{id}/notes")
	@ResponseStatus(HttpStatus.CREATED)
	Mono<NoteResponse> addUserNote(@AuthenticationPrincipal StaffPrincipal principal, @PathVariable String id,
			@Valid @RequestBody NoteRequest body) {
		return this.notes.create(principal, Note.TargetType.USER, id, body.text());
	}

	@Operation(summary = "List notes on a Business (Theja Admin)", description = "Newest first, the latest 200. Every role.")
	@ApiResponse(responseCode = "200", description = "The notes.")
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: every role).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/business-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@GetMapping("/businesses/{id}/notes")
	Mono<List<NoteResponse>> listBusinessNotes(@AuthenticationPrincipal StaffPrincipal principal, @PathVariable String id) {
		return this.notes.list(principal, Note.TargetType.BUSINESS, id);
	}

	@Operation(summary = "Add a note on a Business (Theja Admin)", description = "Internal; can't be edited or deleted; no reason needed. OWNER, SUPPORT, FINANCE.")
	@ApiResponse(responseCode = "201", description = "The note.")
	@ApiResponse(responseCode = "400", description = "Invalid request body (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: OWNER, SUPPORT, FINANCE).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/business-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PostMapping("/businesses/{id}/notes")
	@ResponseStatus(HttpStatus.CREATED)
	Mono<NoteResponse> addBusinessNote(@AuthenticationPrincipal StaffPrincipal principal, @PathVariable String id,
			@Valid @RequestBody NoteRequest body) {
		return this.notes.create(principal, Note.TargetType.BUSINESS, id, body.text());
	}

}
