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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.auth.dto.request.CompleteRequest;
import app.dual.dual_license_server.auth.dto.request.ConsoleTotpRequest;
import app.dual.dual_license_server.auth.dto.request.EmailStartRequest;
import app.dual.dual_license_server.auth.dto.request.EmailVerifyRequest;
import app.dual.dual_license_server.auth.dto.request.IdTokenRequest;
import app.dual.dual_license_server.auth.dto.request.RefreshRequest;
import app.dual.dual_license_server.auth.dto.request.SocialSignUpRequest;
import app.dual.dual_license_server.auth.dto.response.SignInResponse;
import app.dual.dual_license_server.common.OpenApiConfig;
import app.dual.dual_license_server.common.ProblemDoc;
import app.dual.dual_license_server.common.security.CurrentPrincipal;
import app.dual.dual_license_server.common.web.ClientAddress;

/** Public sign-in endpoints. Codes, ID tokens and pending values are never logged or echoed. */
@RestController
@RequestMapping("/v1/auth")
@RequiredArgsConstructor
@Tag(name = "Auth", description = "Sign-in and sign-up (email code, Google, Apple), finishing a sign-in at the device limit, refresh and logout. "
		+ "Every sign-in returns the same token pair; a 409 `/problems/device-limit` means: pick a device to remove and call `/v1/auth/complete`.")
public class AuthController {

	private final EmailCodeService emailCodes;

	private final AuthService auth;

	private final SessionService sessions;

	@Operation(summary = "Send a sign-in or sign-up code", description = "Emails a 6-digit code valid for 10 minutes, replacing any earlier one, and remembers the intent. `SIGN_IN` needs an existing account; `SIGN_UP` needs an email without one (the account is created when the code is verified). Limits run first, so refused requests count too: 5 per hour per email, 100 per hour per IP.")
	@ApiResponse(responseCode = "202", description = "Code sent (handed to the email provider).", content = @Content)
	@ApiResponse(responseCode = "400", description = "Invalid request body (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`client: CONSOLE` only: `/problems/not-business-admin` (also for unknown emails, and a `SIGN_UP` without a pending invite giving console access), `/problems/business-suspended` or `/problems/member-suspended`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/account-not-found`: `SIGN_IN` for an email with no account; no code sent. Includes `invite` with only `hasName` when the email has a pending Business invite.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/account-exists`: `SIGN_UP` for an email that already has an account; no code sent.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "429", description = "`/problems/rate-limited` (with `Retry-After`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "503", description = "`/problems/email-unavailable`: the code could not be sent; nothing was stored. Retry later.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@PostMapping("/email/start")
	@ResponseStatus(HttpStatus.ACCEPTED)
	Mono<Void> startEmail(@Valid @RequestBody EmailStartRequest body, @ClientAddress String clientIp) {
		return this.emailCodes.start(body, clientIp);
	}

	@Operation(summary = "Sign in with an email code", description = "Checks the code (5 wrong attempts allowed, single use), finds the user (linking an EMAIL identity by verified email) or, only for a code requested with `SIGN_UP`, creates it; registers the device and returns tokens. Limit: 200 per hour per IP.")
	@ApiResponse(responseCode = "200", description = "Signed in: token pair, user and device.", content = @Content(schema = @Schema(implementation = SignInResponse.class)))
	@ApiResponse(responseCode = "400", description = "Invalid request body (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "`/problems/invalid-code` (wrong or already used) or `/problems/code-expired`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/account-disabled`: the account is disabled; `/problems/member-suspended` or `/problems/business-suspended` (with `reason`): a suspended Business member or Business; `/problems/no-seat`: an Owner or Admin without a Dual App seat, outside the console; `/problems/console-only`: a Billing member outside the console.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/account-not-found`: a code requested with `SIGN_IN` whose account no longer exists; no account is created.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "410", description = "`/problems/invite-expired`: `inviteToken` names an expired invite for this email.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/device-limit`: the plan's device limit is reached. Lists the active devices and a `pendingSignIn` for `/v1/auth/complete`; no tokens.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "429", description = "`/problems/too-many-attempts` (code deleted; request a new one) or `/problems/rate-limited` (with `Retry-After`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@PostMapping("/email/verify")
	Mono<SignInResponse> verifyEmail(@Valid @RequestBody EmailVerifyRequest body, @ClientAddress String clientIp) {
		return this.auth.signInWithEmail(body, clientIp);
	}

	@Operation(summary = "Finish a console sign-in with 2-step on", description = "After console email sign-in answered `next: TOTP`, exchanges its `pendingToken` and a current authenticator code for tokens. The pending token is single use, lasts 5 minutes and allows 5 wrong codes. Limit: 200 per hour per IP.")
	@ApiResponse(responseCode = "200", description = "Signed in: token pair, user and device.", content = @Content(schema = @Schema(implementation = SignInResponse.class)))
	@ApiResponse(responseCode = "400", description = "Invalid request body (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "`/problems/invalid-totp` (wrong code) or `/problems/invalid-pending-sign-in` (unknown, expired, used, or 5 wrong codes).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/account-disabled`, `/problems/member-suspended` or `/problems/business-suspended`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "429", description = "`/problems/rate-limited` (with `Retry-After`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@PostMapping("/console/totp")
	Mono<SignInResponse> consoleTotp(@Valid @RequestBody ConsoleTotpRequest body, @ClientAddress String clientIp) {
		return this.auth.completeConsoleTotp(body, clientIp);
	}

	@Operation(summary = "Sign in or sign up with Google", description = "Verifies a Google ID token (signature, issuer, audience, expiry, verified email). `SIGN_IN` signs in the existing account (linking Google to an account with the same verified email); `SIGN_UP` creates the account. Registers the device and returns tokens. Limit: 200 per hour per IP.")
	@ApiResponse(responseCode = "200", description = "Signed in: token pair, user and device.", content = @Content(schema = @Schema(implementation = SignInResponse.class)))
	@ApiResponse(responseCode = "400", description = "Invalid request body (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "`/problems/invalid-id-token`: bad, expired or foreign token, or unverified email.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/account-disabled`: the account is disabled; `/problems/member-suspended` or `/problems/business-suspended` (with `reason`): a suspended Business member or Business; `/problems/no-seat`: an Owner or Admin without a Dual App seat, outside the console; `/problems/console-only`: a Billing member outside the console.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/account-not-found`: `SIGN_IN` with no matching account; nothing is written. Includes a `signUpToken` for `POST /v1/auth/oauth/sign-up` when the token had a verified email, and `invite` with the `businessName` (and the `inviteeName` if it has one) when that email has a pending Business invite.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "410", description = "`/problems/invite-expired`: `inviteToken` names an expired invite for this email.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/account-exists` (`SIGN_UP` for an existing account), or `/problems/device-limit` (lists the active devices and a `pendingSignIn` for `/v1/auth/complete`; no tokens).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "422", description = "`/problems/email-required`: `SIGN_UP` without a verified email (Apple without the email scope); no account is created.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "429", description = "`/problems/rate-limited` (with `Retry-After`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@PostMapping("/oauth/google")
	Mono<SignInResponse> google(@Valid @RequestBody IdTokenRequest body, @ClientAddress String clientIp) {
		return this.auth.signInWithGoogle(body, clientIp);
	}

	@Operation(summary = "Sign in or sign up with Apple", description = "Verifies an Apple ID token (signature, issuer, audience, expiry); returning users are found by Apple's `sub` even without an email. `SIGN_IN` signs in the existing account; `SIGN_UP` creates it and needs a verified email. Registers the device and returns tokens. Limit: 200 per hour per IP.")
	@ApiResponse(responseCode = "200", description = "Signed in: token pair, user and device.", content = @Content(schema = @Schema(implementation = SignInResponse.class)))
	@ApiResponse(responseCode = "400", description = "Invalid request body (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "`/problems/invalid-id-token`: bad, expired or foreign token.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/account-disabled`: the account is disabled; `/problems/member-suspended` or `/problems/business-suspended` (with `reason`): a suspended Business member or Business; `/problems/no-seat`: an Owner or Admin without a Dual App seat, outside the console; `/problems/console-only`: a Billing member outside the console.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/account-not-found`: `SIGN_IN` with no matching account; nothing is written. Includes a `signUpToken` for `POST /v1/auth/oauth/sign-up` when the token had a verified email, and `invite` with the `businessName` (and the `inviteeName` if it has one) when that email has a pending Business invite.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "410", description = "`/problems/invite-expired`: `inviteToken` names an expired invite for this email.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/account-exists` (`SIGN_UP` for an existing account), or `/problems/device-limit` (lists the active devices and a `pendingSignIn` for `/v1/auth/complete`; no tokens).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "422", description = "`/problems/email-required`: `SIGN_UP` without a verified email (Apple without the email scope); no account is created.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "429", description = "`/problems/rate-limited` (with `Retry-After`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@PostMapping("/oauth/apple")
	Mono<SignInResponse> apple(@Valid @RequestBody IdTokenRequest body, @ClientAddress String clientIp) {
		return this.auth.signInWithApple(body, clientIp);
	}

	@Operation(summary = "Create the account offered after a social sign-in", description = "Uses the single-use `signUpToken` from a 404 `/problems/account-not-found` (Google or Apple `SIGN_IN`) to create the account with that verified identity, then registers the device and returns tokens. Limit: 30 per hour per IP.")
	@ApiResponse(responseCode = "200", description = "Signed in: token pair, user and device.", content = @Content(schema = @Schema(implementation = SignInResponse.class)))
	@ApiResponse(responseCode = "400", description = "Invalid request body (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "`/problems/invalid-sign-up-token`: unknown, used or expired token.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/account-disabled`: the account is disabled; `/problems/member-suspended` or `/problems/business-suspended` (with `reason`): a suspended Business member or Business; `/problems/no-seat`: an Owner or Admin without a Dual App seat, outside the console; `/problems/console-only`: a Billing member outside the console.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "410", description = "`/problems/invite-expired`: `inviteToken` names an expired invite for this email.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/account-exists` (the account was created meanwhile), or `/problems/device-limit`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "429", description = "`/problems/rate-limited` (with `Retry-After`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@PostMapping("/oauth/sign-up")
	Mono<SignInResponse> socialSignUp(@Valid @RequestBody SocialSignUpRequest body, @ClientAddress String clientIp) {
		return this.auth.signUpWithSocial(body, clientIp);
	}

	@Operation(summary = "Finish a sign-in by removing a device", description = "After a 409 `/problems/device-limit`: revokes the chosen device and its refresh tokens, registers the new device and returns tokens, without signing in again. Limit: 30 per hour per IP.")
	@ApiResponse(responseCode = "200", description = "Signed in: token pair, user and device.", content = @Content(schema = @Schema(implementation = SignInResponse.class)))
	@ApiResponse(responseCode = "400", description = "Invalid request body (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "`/problems/invalid-pending-sign-in`: unknown, used or expired `pendingSignIn`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/account-disabled`: the account is disabled; `/problems/member-suspended` or `/problems/business-suspended` (with `reason`): a suspended Business member or Business; `/problems/no-seat`: an Owner or Admin without a Dual App seat, outside the console; `/problems/console-only`: a Billing member outside the console.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/device-not-found`: not an active device of this user; the `pendingSignIn` stays usable.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/device-limit`: still at the limit (another device signed in meanwhile); carries a new `pendingSignIn`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "429", description = "`/problems/rate-limited` (with `Retry-After`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@PostMapping("/complete")
	Mono<SignInResponse> complete(@Valid @RequestBody CompleteRequest body, @ClientAddress String clientIp) {
		return this.sessions.complete(body, clientIp);
	}

	@Operation(summary = "Refresh the token pair", description = "Uses up the refresh token and returns a new pair with the user's current plan. Reusing a used token revokes that device's whole token family.")
	@ApiResponse(responseCode = "200", description = "New token pair.", content = @Content(schema = @Schema(implementation = SignInResponse.class)))
	@ApiResponse(responseCode = "400", description = "Invalid request body (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "`/problems/invalid-refresh-token` (unknown, expired or revoked) or `/problems/token-reused` (family revoked).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/device-wiped`: an admin wiped this device (delete the Business data); `/problems/device-removed`: the device was removed from the account (erase its accounts); `/problems/account-disabled`: the account is disabled; `/problems/member-suspended` or `/problems/business-suspended` (with `reason`): a suspended Business member or Business; `/problems/no-seat`: an Owner or Admin without a Dual App seat, outside the console; `/problems/console-only`: a Billing member outside the console.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@PostMapping("/refresh")
	Mono<SignInResponse> refresh(@Valid @RequestBody RefreshRequest body) {
		return this.sessions.refresh(body);
	}

	@Operation(summary = "Log out this device", description = "Revokes the calling device and its refresh tokens (same as deleting it), freeing its device slot. The access token stops working immediately.")
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@ApiResponse(responseCode = "204", description = "Logged out.", content = @Content)
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@PostMapping("/logout")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	Mono<Void> logout(@AuthenticationPrincipal CurrentPrincipal principal) {
		return this.sessions.logout(principal);
	}

}
