package app.dual.dual_license_server.auth;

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

import app.dual.dual_license_server.auth.dto.request.TotpCodeRequest;
import app.dual.dual_license_server.auth.dto.response.ConsoleTotpSetupResponse;
import app.dual.dual_license_server.common.OpenApiConfig;
import app.dual.dual_license_server.common.ProblemDoc;
import app.dual.dual_license_server.common.security.CurrentPrincipal;

/** Optional 2-step sign-in for the Business console, managed from a console session. */
@RestController
@RequiredArgsConstructor
@Tag(name = "Me")
@SecurityRequirement(name = OpenApiConfig.BEARER)
public class ConsoleTwoStepController {

	private final ConsoleTwoStepService twoStep;

	@Operation(summary = "Set up console 2-step sign-in", description = "Returns a new authenticator secret (replacing one not yet enabled). Nothing changes at sign-in until it is enabled with a code. Console sessions only.")
	@ApiResponse(responseCode = "200", description = "The secret and its `otpauth://` URI.")
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/console-only`: not a console session.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/console-2fa-enabled`: already on; disable it first.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@PostMapping("/v1/me/console-2fa/setup")
	Mono<ConsoleTotpSetupResponse> setupConsoleTwoStep(@AuthenticationPrincipal CurrentPrincipal principal) {
		return this.twoStep.setup(principal);
	}

	@Operation(summary = "Enable console 2-step sign-in", description = "With a current code from the set-up secret, console email sign-in then also asks for an authenticator code. Console sessions only.")
	@ApiResponse(responseCode = "204", description = "Enabled.", content = @Content)
	@ApiResponse(responseCode = "400", description = "Invalid request body (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "`/problems/invalid-totp` (wrong code, or not set up), or a missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/console-only`: not a console session.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@PostMapping("/v1/me/console-2fa/enable")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	Mono<Void> enableConsoleTwoStep(@AuthenticationPrincipal CurrentPrincipal principal, @Valid @RequestBody TotpCodeRequest body) {
		return this.twoStep.enable(principal, body.code());
	}

	@Operation(summary = "Disable console 2-step sign-in", description = "With a current code, turns it off and removes the secret. Console sessions only.")
	@ApiResponse(responseCode = "204", description = "Disabled (or was off).", content = @Content)
	@ApiResponse(responseCode = "400", description = "Invalid request body (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "`/problems/invalid-totp`, or a missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/console-only`: not a console session.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@PostMapping("/v1/me/console-2fa/disable")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	Mono<Void> disableConsoleTwoStep(@AuthenticationPrincipal CurrentPrincipal principal, @Valid @RequestBody TotpCodeRequest body) {
		return this.twoStep.disable(principal, body.code());
	}

}
