package app.dual.dual_license_server.business;

import java.time.Instant;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.business.dto.response.AuditPageResponse;
import app.dual.dual_license_server.common.OpenApiConfig;
import app.dual.dual_license_server.common.ProblemDoc;
import app.dual.dual_license_server.common.security.CurrentPrincipal;

/** The caller's Business's audit log. */
@RestController
@RequestMapping("/v1/business/audit")
@RequiredArgsConstructor
@Tag(name = "Audit", description = "What happened in the Business: who did what, to which member, workspace or linked account, from which device and IP. Owner and Admin only; the last 365 days.")
public class AuditController {

	private final AuditService audit;

	@Operation(summary = "List audit events", description = "Newest first, the last 365 days only. `userId` matches the actor or the target member; `q` searches the actor's name and the target's label (case-insensitive). `page` starts at 0.")
	@ApiResponse(responseCode = "200", description = "A page of events and the total.")
	@ApiResponse(responseCode = "400", description = "`page` below 0 or `size` outside 1–100, with field errors (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/business-role-required`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@GetMapping
	Mono<AuditPageResponse> listAuditEvents(@AuthenticationPrincipal CurrentPrincipal principal,
			@Parameter(description = "A member: events they did or that were done to them.") @RequestParam(required = false) String userId,
			@Parameter(description = "An action, e.g. `member.suspend`.") @RequestParam(required = false) String action,
			@Parameter(description = "A workspace id.") @RequestParam(required = false) String workspaceId,
			@Parameter(description = "Text in the actor's name or the target's label.") @RequestParam(required = false) String q,
			@Parameter(description = "From (inclusive).", example = "2026-12-01T00:00:00Z") @RequestParam(required = false) Instant from,
			@Parameter(description = "To (exclusive).", example = "2026-12-18T00:00:00Z") @RequestParam(required = false) Instant to,
			@Parameter(description = "Page, from 0.") @RequestParam(defaultValue = "0") int page,
			@Parameter(description = "Page size, 1 to 100.") @RequestParam(defaultValue = "50") int size) {
		return this.audit.list(principal.userId(), userId, action, workspaceId, q, from, to, page, size);
	}

	@Operation(summary = "Export audit events as CSV", description = "The same filters as the list, newest first, at most 10,000 rows. Columns: Time (ISO-8601, UTC), Who, Role, Action, Target, Workspace, Device, IP address. Limit: 10 per hour per Business.")
	@ApiResponse(responseCode = "200", description = "CSV file.", content = @Content(mediaType = "text/csv", schema = @Schema(type = "string")))
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/business-role-required`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "429", description = "`/problems/rate-limited` (with `Retry-After`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@GetMapping(path = "/export", produces = "text/csv")
	Mono<ResponseEntity<String>> exportAuditEvents(@AuthenticationPrincipal CurrentPrincipal principal,
			@Parameter(description = "A member: events they did or that were done to them.") @RequestParam(required = false) String userId,
			@Parameter(description = "An action, e.g. `member.suspend`.") @RequestParam(required = false) String action,
			@Parameter(description = "A workspace id.") @RequestParam(required = false) String workspaceId,
			@Parameter(description = "Text in the actor's name or the target's label.") @RequestParam(required = false) String q,
			@Parameter(description = "From (inclusive).", example = "2026-12-01T00:00:00Z") @RequestParam(required = false) Instant from,
			@Parameter(description = "To (exclusive).", example = "2026-12-18T00:00:00Z") @RequestParam(required = false) Instant to) {
		return this.audit.export(principal.userId(), userId, action, workspaceId, q, from, to)
			.map(csv -> ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"audit.csv\"").body(csv));
	}

}
