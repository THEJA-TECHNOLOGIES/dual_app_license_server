package app.dual.dual_license_server.billing;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.billing.dto.request.WebHandoffVerifyRequest;
import app.dual.dual_license_server.billing.dto.request.WebSubscriptionStartRequest;
import app.dual.dual_license_server.billing.dto.request.WebSubscriptionVerifyRequest;
import app.dual.dual_license_server.billing.dto.response.WebHandoffResponse;
import app.dual.dual_license_server.billing.dto.response.WebSessionResponse;
import app.dual.dual_license_server.billing.dto.response.WebSubscriptionResponse;
import app.dual.dual_license_server.common.OpenApiConfig;
import app.dual.dual_license_server.common.ProblemDoc;
import app.dual.dual_license_server.common.security.CurrentPrincipal;
import app.dual.dual_license_server.common.web.ClientAddress;

/** The website's Manage subscription page: its own 30-minute session, never an access token. */
@RestController
@RequestMapping("/v1/web/subscription")
@RequiredArgsConstructor
@Tag(name = "Manage subscription (website)", description = "Personal users. Read-only for now. All but `/handoff` take no access token; `GET` and `/logout` take the session `token` as the Bearer value.")
public class WebSubscriptionController {

	private final WebSubscriptionService web;

	@Operation(summary = "Email a sign-in code", description = "Emails a 6-digit code (10 minutes, 5 tries) if an active Personal account uses this address; the answer is the same when none does. Limits, counted for every address: 5 per hour per email, 100 per hour per IP.")
	@ApiResponse(responseCode = "202", description = "Accepted; a code was sent if the account exists.", content = @Content)
	@ApiResponse(responseCode = "400", description = "Invalid request body (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "429", description = "`/problems/rate-limited` (with `Retry-After`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "503", description = "`/problems/email-unavailable`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@PostMapping("/start")
	@ResponseStatus(HttpStatus.ACCEPTED)
	Mono<Void> startWebSubscription(@Valid @RequestBody WebSubscriptionStartRequest body, @ClientAddress String clientIp) {
		return this.web.start(body.email(), clientIp);
	}

	@Operation(summary = "Sign in with the emailed code")
	@ApiResponse(responseCode = "200", description = "A session that ends after 30 minutes and can't be extended.")
	@ApiResponse(responseCode = "400", description = "Invalid request body (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "`/problems/invalid-code` (also when no account uses the address) or `/problems/code-expired`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "429", description = "`/problems/too-many-attempts` (5 wrong codes) or `/problems/rate-limited` (200 checks per hour per IP, with `Retry-After`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@PostMapping("/verify")
	Mono<WebSessionResponse> verifyWebSubscription(@Valid @RequestBody WebSubscriptionVerifyRequest body, @ClientAddress String clientIp) {
		return this.web.verify(body.email(), body.code(), clientIp);
	}

	@Operation(summary = "Open the page from the app", description = "For the signed-in app: a code that works once within 2 minutes. Open `/manage-subscription#code=<code>` on the website with it. At most 30 per hour per user.", security = @SecurityRequirement(name = OpenApiConfig.BEARER))
	@ApiResponse(responseCode = "200", description = "The code.")
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/personal-only`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "429", description = "`/problems/rate-limited` (with `Retry-After`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@PostMapping("/handoff")
	Mono<WebHandoffResponse> createWebHandoff(@AuthenticationPrincipal CurrentPrincipal principal) {
		return this.web.handoff(principal.userId());
	}

	@Operation(summary = "Sign in with the app's code", description = "Uses the code up. On any error, show the email step.")
	@ApiResponse(responseCode = "200", description = "The same 30-minute session as `/verify`.")
	@ApiResponse(responseCode = "400", description = "Invalid request body (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "`/problems/invalid-handoff` (unknown, used or expired).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "429", description = "`/problems/rate-limited` (200 checks per hour per IP, with `Retry-After`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@PostMapping("/handoff/verify")
	Mono<WebSessionResponse> verifyWebHandoff(@Valid @RequestBody WebHandoffVerifyRequest body, @ClientAddress String clientIp) {
		return this.web.verifyHandoff(body.code(), clientIp);
	}

	@Operation(summary = "The plan to show", security = @SecurityRequirement(name = OpenApiConfig.BEARER))
	@ApiResponse(responseCode = "200", description = "The user's plan and subscription.")
	@ApiResponse(responseCode = "401", description = "`/problems/session-expired` (missing, ended or unknown session).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@GetMapping
	Mono<WebSubscriptionResponse> webSubscription(
			@Parameter(hidden = true) @RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
		return this.web.view(authorization);
	}

	@Operation(summary = "Sign out", security = @SecurityRequirement(name = OpenApiConfig.BEARER))
	@ApiResponse(responseCode = "204", description = "The session is over (also when it already was).", content = @Content)
	@PostMapping("/logout")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	Mono<Void> logoutWebSubscription(
			@Parameter(hidden = true) @RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
		return this.web.logout(authorization);
	}

}
