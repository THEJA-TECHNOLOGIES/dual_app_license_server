package app.dual.dual_license_server.admin;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.admin.dto.request.AdminStepUpRequest;
import app.dual.dual_license_server.admin.dto.response.AdminTestAccountsResetResponse;
import app.dual.dual_license_server.common.OpenApiConfig;
import app.dual.dual_license_server.common.ProblemDoc;

/** Resets test accounts; without {@code app.test-accounts.enabled} (never under prod) the path does not exist (404). */
@RestController
@RequestMapping("/admin/v1/test-accounts")
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "app.test-accounts", name = "enabled", havingValue = "true")
@Tag(name = "Theja Admin")
public class AdminTestAccountController {

	private final TestAccountResetService testAccounts;

	@Operation(summary = "Reset test accounts (Theja Admin)", description = "Permanently deletes every user, staff member (not the caller) and invite whose email is a test address (`app.test-accounts.email-pattern`), and every Business a test address owns, with their data; their Razorpay subscriptions are cancelled at once. Other accounts and Businesses stay. Local and test servers only: 404 where it is off. Step-up. Audited `test-accounts.reset`. OWNER.")
	@ApiResponse(responseCode = "200", description = "What was deleted.")
	@ApiResponse(responseCode = "400", description = "Invalid request (`about:blank`, with `errors` per field), e.g. a missing or short `reason`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "`/problems/step-up-required`, or a missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: OWNER).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PostMapping("/reset")
	Mono<AdminTestAccountsResetResponse> resetTestAccounts(@AuthenticationPrincipal StaffPrincipal principal,
			@Valid @RequestBody AdminStepUpRequest body) {
		return this.testAccounts.reset(principal, body.reason(), body.totpCode());
	}

}
