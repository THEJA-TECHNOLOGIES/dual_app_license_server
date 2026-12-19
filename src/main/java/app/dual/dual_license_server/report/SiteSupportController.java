package app.dual.dual_license_server.report;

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
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.common.OpenApiConfig;
import app.dual.dual_license_server.common.ProblemDoc;
import app.dual.dual_license_server.report.dto.response.SiteSupportListResponse;

@RestController
@RequiredArgsConstructor
@Tag(name = "Reports")
@SecurityRequirement(name = OpenApiConfig.BEARER)
public class SiteSupportController {

	private final SiteSupportService siteSupport;

	@Operation(summary = "Site support list", description = "How well Dual App supports each linked account type and known domain, kept by Theja. Send the last `ETag` as `If-None-Match` to get 304 when nothing changed.")
	@ApiResponse(responseCode = "200", description = "Every entry, with an `ETag`.")
	@ApiResponse(responseCode = "304", description = "Not modified.", content = @Content)
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token, removed device or disabled account (`about:blank`).",
			content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@GetMapping("/v1/site-support")
	Mono<ResponseEntity<SiteSupportListResponse>> siteSupport(
			@Parameter(description = "The `ETag` of the last list.") @RequestHeader(name = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch) {
		return this.siteSupport.list(ifNoneMatch);
	}

}
