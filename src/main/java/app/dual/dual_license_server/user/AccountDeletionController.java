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
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.common.OpenApiConfig;
import app.dual.dual_license_server.common.ProblemDoc;
import app.dual.dual_license_server.common.web.ClientAddress;
import app.dual.dual_license_server.common.security.CurrentPrincipal;
import app.dual.dual_license_server.user.dto.request.DeletionConfirmRequest;
import app.dual.dual_license_server.user.dto.response.AccountDeletionResponse;
import app.dual.dual_license_server.user.dto.response.DeletionStartResponse;

/** Deleting the signed-in account (app or console), confirmed with an emailed code. */
@RestController
@RequiredArgsConstructor
@Tag(name = "Me")
@SecurityRequirement(name = OpenApiConfig.BEARER)
public class AccountDeletionController {

	private final AccountDeletionService deletion;

	@Operation(summary = "Start deleting the account", description = "Emails a 6-digit code (10 minutes, 5 tries) to the account's address. A Business Owner must transfer ownership first. Limits: 5 per hour per email, 100 per hour per IP.")
	@ApiResponse(responseCode = "202", description = "Code sent.")
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token, removed device or disabled account (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/owner-must-transfer`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "429", description = "`/problems/rate-limited` (with `Retry-After`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "503", description = "`/problems/email-unavailable`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@PostMapping("/v1/me/deletion/start")
	@ResponseStatus(HttpStatus.ACCEPTED)
	Mono<DeletionStartResponse> startAccountDeletion(@AuthenticationPrincipal CurrentPrincipal principal, @ClientAddress String clientIp) {
		return this.deletion.start(principal.userId(), clientIp).map(DeletionStartResponse::new);
	}

	@Operation(summary = "Delete the account", description = "With the emailed code, deletes the account at once: a Business member leaves their Business (workspace linked accounts stay), every device is signed out, Personal linked accounts and sign-in data are removed, and the email can sign up again as a new account. An email confirms it.")
	@ApiResponse(responseCode = "200", description = "Deleted, but an App Store or Google Play subscription still renews: the user must cancel it in the store (`storeSubscriptionActive: true`).")
	@ApiResponse(responseCode = "204", description = "Deleted.", content = @Content)
	@ApiResponse(responseCode = "400", description = "Invalid request body (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "`/problems/invalid-code`, `/problems/code-expired`, or a missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/owner-must-transfer`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "429", description = "`/problems/too-many-attempts` (5 wrong codes).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@PostMapping("/v1/me/deletion/confirm")
	Mono<ResponseEntity<AccountDeletionResponse>> confirmAccountDeletion(@AuthenticationPrincipal CurrentPrincipal principal,
			@Valid @RequestBody DeletionConfirmRequest body, @ClientAddress String clientIp) {
		return this.deletion.confirm(principal.userId(), body.code(), body.appleAuthorizationCode(), clientIp)
			.map(storeActive -> storeActive ? ResponseEntity.ok(new AccountDeletionResponse(true))
					: ResponseEntity.noContent().<AccountDeletionResponse>build());
	}

}
