package app.dual.dual_license_server.user;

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
import app.dual.dual_license_server.user.dto.request.UpgradeViewedRequest;

/** Product moments the app reports, for later analytics. */
@RestController
@RequiredArgsConstructor
@Tag(name = "Events", description = "Product moments the app reports.")
@SecurityRequirement(name = OpenApiConfig.BEARER)
public class ProductEventController {

	private final ProductEventService events;

	@Operation(summary = "Report that the upgrade offer was shown", description = "Kept once per user per India day; later reports that day are ignored. Limit: 60 per hour per user.")
	@ApiResponse(responseCode = "204", description = "Noted.", content = @Content)
	@ApiResponse(responseCode = "400", description = "Invalid request body (`about:blank`, with `errors` per field), e.g. an unknown `source`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "429", description = "`/problems/rate-limited` (with `Retry-After`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@PostMapping("/v1/events/upgrade-viewed")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	Mono<Void> upgradeViewed(@AuthenticationPrincipal CurrentPrincipal principal, @Valid @RequestBody UpgradeViewedRequest body) {
		return this.events.upgradeViewed(principal, body);
	}

}
