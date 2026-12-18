package app.dual.dual_license_server.admin;

import java.time.Instant;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.admin.dto.response.AdminAuditPageResponse;
import app.dual.dual_license_server.common.OpenApiConfig;
import app.dual.dual_license_server.common.ProblemDoc;

/** Theja Admin's view of {@code audit_events}. */
@RestController
@RequestMapping("/admin/v1/audit-events")
@RequiredArgsConstructor
@Tag(name = "Theja Admin")
public class AdminAuditController {

	private final StaffAuditService audit;

	@Operation(summary = "List audit events (Theja Admin)", description = "Newest first. OWNER sees every event, Business (USER) and Theja (STAFF); SUPPORT and FINANCE only their own staff actions; VIEWER none. `staffId` limits to one staff member's actions. `page` starts at 0.")
	@ApiResponse(responseCode = "200", description = "A page of events and the total.")
	@ApiResponse(responseCode = "400", description = "`page` below 0 or `size` outside 1–100 (`about:blank`, with `errors`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: OWNER, SUPPORT, FINANCE) or `/problems/admin-ip-not-allowed`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@GetMapping
	Mono<AdminAuditPageResponse> listAdminAuditEvents(@AuthenticationPrincipal StaffPrincipal principal,
			@Parameter(description = "A staff id: their actions.") @RequestParam(required = false) String staffId,
			@Parameter(description = "An action, e.g. `user.disable`.") @RequestParam(required = false) String action,
			@Parameter(description = "e.g. `user`, `staff`, `linked-account`, `member`.") @RequestParam(required = false) String targetType,
			@Parameter(description = "The target's id.") @RequestParam(required = false) String targetId,
			@Parameter(description = "A Business id.") @RequestParam(required = false) String businessId,
			@Parameter(description = "From (inclusive).", example = "2026-12-01T00:00:00Z") @RequestParam(required = false) Instant from,
			@Parameter(description = "To (exclusive).", example = "2026-12-18T00:00:00Z") @RequestParam(required = false) Instant to,
			@Parameter(description = "Page, from 0.") @RequestParam(defaultValue = "0") int page,
			@Parameter(description = "Page size, 1 to 100.") @RequestParam(defaultValue = "50") int size) {
		return this.audit.list(principal, staffId, action, targetType, targetId, businessId, from, to, page, size);
	}

}
