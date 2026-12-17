package app.dual.dual_license_server.report;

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
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.common.OpenApiConfig;
import app.dual.dual_license_server.common.ProblemDoc;
import app.dual.dual_license_server.common.security.CurrentPrincipal;
import app.dual.dual_license_server.report.dto.request.SiteFailuresRequest;

@RestController
@RequiredArgsConstructor
@Tag(name = "Reports", description = "Reports from the apps, such as websites that fail to load in Dual App.")
@SecurityRequirement(name = OpenApiConfig.BEARER)
public class SiteFailureController {

	private final SiteFailureService siteFailures;

	@Operation(summary = "Report sites that failed to load", description = "1 to 50 reports per call; domains are bare lower-case hosts. Limit: 100 calls per hour per device.")
	@ApiResponse(responseCode = "202", description = "Accepted.", content = @Content)
	@ApiResponse(responseCode = "400", description = "Invalid body, with field errors such as `reports[0].domain` (`about:blank`).",
			content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token, removed device or disabled account (`about:blank`).",
			content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "429", description = "`/problems/rate-limited` (with `Retry-After`).",
			content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@PostMapping("/v1/reports/site-failures")
	@ResponseStatus(HttpStatus.ACCEPTED)
	Mono<Void> reportSiteFailures(@AuthenticationPrincipal CurrentPrincipal principal, @Valid @RequestBody SiteFailuresRequest body) {
		return this.siteFailures.report(principal.userId(), principal.deviceId(), body);
	}

}
