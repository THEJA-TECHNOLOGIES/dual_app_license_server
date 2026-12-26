package app.dual.dual_license_server.user;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.common.OpenApiConfig;
import app.dual.dual_license_server.common.ProblemDoc;
import app.dual.dual_license_server.common.web.ClientAddress;
import app.dual.dual_license_server.user.dto.request.AccountDeletionConfirmRequest;
import app.dual.dual_license_server.user.dto.request.AccountDeletionStartRequest;
import app.dual.dual_license_server.user.dto.request.AccountDeletionVerifyRequest;
import app.dual.dual_license_server.user.dto.response.AccountDeletionResponse;
import app.dual.dual_license_server.user.dto.response.AccountDeletionVerifyResponse;

/** Deleting an account from the website without signing in: email, code, then a single-use token. */
@RestController
@RequestMapping("/v1/account-deletion")
@RequiredArgsConstructor
@Tag(name = "Account deletion", description = "For the website's \"Delete my account\" page; no sign-in. Apps use `/v1/me/deletion`.")
public class WebsiteAccountDeletionController {

	private final AccountDeletionService deletion;

	@Operation(summary = "Email a deletion code", description = "Emails a 6-digit code (10 minutes, 5 tries) if an active account uses this address; the answer is the same when none does. Limits, counted for every address: 5 per hour per email, 100 per hour per IP.")
	@ApiResponse(responseCode = "202", description = "Accepted; a code was sent if the account exists.", content = @Content)
	@ApiResponse(responseCode = "400", description = "Invalid email (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "429", description = "`/problems/rate-limited` (with `Retry-After`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "503", description = "`/problems/email-unavailable`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@PostMapping("/start")
	@ResponseStatus(HttpStatus.ACCEPTED)
	Mono<Void> startWebsiteAccountDeletion(@Valid @RequestBody AccountDeletionStartRequest body, @ClientAddress String clientIp) {
		return this.deletion.startByEmail(body.email(), clientIp);
	}

	@Operation(summary = "Check the deletion code", description = "With the emailed code, returns what will be deleted and a `deletionToken` (single use, 10 minutes). Nothing is deleted yet.")
	@ApiResponse(responseCode = "200", description = "The token and the account's summary.")
	@ApiResponse(responseCode = "400", description = "Invalid request body (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "`/problems/invalid-code` (also when no account uses the address) or `/problems/code-expired`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/owner-must-transfer`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "429", description = "`/problems/too-many-attempts` (5 wrong codes) or `/problems/rate-limited` (200 checks per hour per IP, with `Retry-After`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@PostMapping("/verify")
	Mono<AccountDeletionVerifyResponse> verifyWebsiteAccountDeletion(@Valid @RequestBody AccountDeletionVerifyRequest body,
			@ClientAddress String clientIp) {
		return this.deletion.verifyByEmail(body.email(), body.code(), clientIp);
	}

	@Operation(summary = "Delete the account", description = "Uses the `deletionToken` up and deletes the account at once, exactly like `POST /v1/me/deletion/confirm`.")
	@ApiResponse(responseCode = "200", description = "Deleted, but an App Store or Google Play subscription still renews: the user must cancel it in the store (`storeSubscriptionActive: true`).")
	@ApiResponse(responseCode = "204", description = "Deleted.", content = @Content)
	@ApiResponse(responseCode = "400", description = "Invalid request body (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "`/problems/invalid-deletion-token` (unknown, used or expired).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/owner-must-transfer`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@PostMapping("/confirm")
	Mono<ResponseEntity<AccountDeletionResponse>> confirmWebsiteAccountDeletion(@Valid @RequestBody AccountDeletionConfirmRequest body) {
		return this.deletion.confirmByToken(body.deletionToken())
			.map(storeActive -> storeActive ? ResponseEntity.ok(new AccountDeletionResponse(true))
					: ResponseEntity.noContent().<AccountDeletionResponse>build());
	}

}
