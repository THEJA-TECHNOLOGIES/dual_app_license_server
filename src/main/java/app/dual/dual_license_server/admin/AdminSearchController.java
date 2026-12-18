package app.dual.dual_license_server.admin;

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

import app.dual.dual_license_server.admin.dto.response.SearchResponse;
import app.dual.dual_license_server.common.OpenApiConfig;
import app.dual.dual_license_server.common.ProblemDoc;

/** Theja Admin search across users, Businesses and devices. */
@RestController
@RequestMapping("/admin/v1/search")
@RequiredArgsConstructor
@Tag(name = "Theja Admin")
public class AdminSearchController {

	private final AdminUserService users;

	@Operation(summary = "Search (Theja Admin)", description = "Up to 10 of each: users by email prefix or exact id, Businesses by name prefix (case-insensitive) or exact id, devices by exact id or install id (with their user). Every role.")
	@ApiResponse(responseCode = "200", description = "Results by kind.")
	@ApiResponse(responseCode = "400", description = "`q` missing or under 2 characters (`about:blank`, with `errors`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: every role) or `/problems/admin-ip-not-allowed`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@GetMapping
	Mono<SearchResponse> adminSearch(@AuthenticationPrincipal StaffPrincipal principal,
			@Parameter(description = "At least 2 characters.") @RequestParam(required = false) String q) {
		return this.users.search(principal, q);
	}

}
