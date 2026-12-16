package app.dual.dual_license_server.auth;

import java.time.Duration;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.http.ResponseEntity;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.common.ClientIp;
import app.dual.dual_license_server.common.OpenApiConfig;
import app.dual.dual_license_server.common.ProblemDoc;
import app.dual.dual_license_server.common.ratelimit.RateLimiter;
import app.dual.dual_license_server.common.security.CurrentPrincipal;
import app.dual.dual_license_server.device.DeviceInfo;
import app.dual.dual_license_server.user.Identity.Provider;

/** Public sign-in endpoints. Codes, ID tokens and pending values are never logged or echoed. */
@RestController
@RequestMapping("/v1/auth")
@Tag(name = "Auth", description = "Sign-in (email code, Google, Apple), finishing a sign-in at the device limit, refresh and logout. "
		+ "Every sign-in returns the same token pair; a 409 `/problems/device-limit` means: pick a device to remove and call `/v1/auth/complete`.")
public class AuthController {

	@Schema(description = "Address to send a 6-digit code to (trimmed and lower-cased), and whether the user is signing in or creating an account.")
	public record EmailStartRequest(@Schema(example = "asha@example.com") @NotBlank @Email @Size(max = 254) String email,
			@Schema(example = "SIGN_IN") @NotNull EmailIntent intent) {
	}

	@Schema(description = "The emailed code plus the device signing in.")
	public record EmailVerifyRequest(@Schema(example = "asha@example.com") @NotBlank @Email @Size(max = 254) String email,
			@Schema(description = "The 6-digit code from the email.", example = "482913") @NotBlank @Pattern(regexp = "\\d{6}") String code,
			@NotNull @Valid DeviceInfo device) {

		@Override
		public String toString() {
			return "EmailVerifyRequest[device=" + this.device + "]";
		}

	}

	@Schema(description = "An ID token from Google or Apple sign-in on the device, plus the device signing in.")
	public record IdTokenRequest(
			@Schema(description = "The provider's ID token (JWT) as returned to the app.", example = "eyJhbGciOiJSUzI1NiIsImtpZCI6Ij...") @NotBlank @Size(max = 8192) String idToken,
			@NotNull @Valid DeviceInfo device) {

		@Override
		public String toString() {
			return "IdTokenRequest[device=" + this.device + "]";
		}

	}

	@Schema(description = "Finishes a sign-in refused with `/problems/device-limit`.")
	public record CompleteRequest(
			@Schema(description = "`pendingSignIn` from the 409 response (single use, 5 minutes).", example = "q3V1c2Vyc2lnbmlu...") @NotBlank @Size(max = 128) String pendingSignIn,
			@Schema(description = "Id of one of the user's devices listed in the 409 response.", example = "01936f3a-7b2c-7d4e-9f10-2a3b4c5d6e7f") @NotBlank @Size(max = 64) String removeDeviceId) {

		@Override
		public String toString() {
			return "CompleteRequest[removeDeviceId=" + this.removeDeviceId + "]";
		}

	}

	@Schema(description = "The current refresh token; it is used up and replaced.")
	public record RefreshRequest(
			@Schema(example = "Jt3mQ0x2b9pVd8zK1uA7cE4fH6iL5nR0sT2wY3xZ9q") @NotBlank @Size(max = 128) String refreshToken) {

		@Override
		public String toString() {
			return "RefreshRequest[]";
		}

	}

	private static final Duration HOUR = Duration.ofHours(1);

	/**
	 * Separate per-IP budgets per hour, loose enough for carrier NAT (many phones behind one
	 * address). Code sends are limited in {@link EmailCodeService}.
	 */
	enum Budget {

		CODE_CHECK("verify-ip:", 200), GOOGLE("google-ip:", 200), APPLE("apple-ip:", 200), COMPLETE("complete-ip:", 30);

		final String keyPrefix;

		final int perHour;

		Budget(String keyPrefix, int perHour) {
			this.keyPrefix = keyPrefix;
			this.perHour = perHour;
		}

	}

	private final EmailCodeService emailCodes;

	private final SocialTokenVerifier socialTokens;

	private final AuthService auth;

	private final RateLimiter rateLimiter;

	private final ClientIp clientIp;

	public AuthController(EmailCodeService emailCodes, SocialTokenVerifier socialTokens, AuthService auth,
			RateLimiter rateLimiter, ClientIp clientIp) {
		this.emailCodes = emailCodes;
		this.socialTokens = socialTokens;
		this.auth = auth;
		this.rateLimiter = rateLimiter;
		this.clientIp = clientIp;
	}

	/** Always 202 with an empty body, whether or not the email belongs to a user. */
	@Operation(summary = "Send a sign-in or sign-up code", description = "Emails a 6-digit code valid for 10 minutes, replacing any earlier one, and remembers the intent. `SIGN_IN` needs an existing account; `SIGN_UP` needs an email without one (the account is created when the code is verified). Limits run first, so refused requests count too: 5 per hour per email, 100 per hour per IP.")
	@ApiResponse(responseCode = "202", description = "Code sent.", content = @Content)
	@ApiResponse(responseCode = "400", description = "Invalid request body (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/account-not-found`: `SIGN_IN` for an email with no account; no code sent.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/account-exists`: `SIGN_UP` for an email that already has an account; no code sent.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "429", description = "`/problems/rate-limited` (with `Retry-After`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@PostMapping("/email/start")
	Mono<ResponseEntity<Void>> startEmail(@Valid @RequestBody EmailStartRequest body, ServerHttpRequest request) {
		return this.emailCodes.start(body.email(), body.intent(), this.clientIp.of(request))
			.thenReturn(ResponseEntity.accepted().build());
	}

	@Operation(summary = "Sign in with an email code", description = "Checks the code (5 wrong attempts allowed, single use), finds the user (linking an EMAIL identity by verified email) or, only for a code requested with `SIGN_UP`, creates it; registers the device and returns tokens. Limit: 200 per hour per IP.")
	@ApiResponse(responseCode = "200", description = "Signed in: token pair, user and device.", content = @Content(schema = @Schema(implementation = SignInResult.class)))
	@ApiResponse(responseCode = "400", description = "Invalid request body (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "`/problems/invalid-code` (wrong or already used) or `/problems/code-expired`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/account-disabled`: the account is disabled.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/account-not-found`: a code requested with `SIGN_IN` whose account no longer exists; no account is created.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/device-limit`: the plan's device limit is reached. Lists the active devices and a `pendingSignIn` for `/v1/auth/complete`; no tokens.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "429", description = "`/problems/too-many-attempts` (code deleted; request a new one) or `/problems/rate-limited` (with `Retry-After`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@PostMapping("/email/verify")
	Mono<SignInResult> verifyEmail(@Valid @RequestBody EmailVerifyRequest body, ServerHttpRequest request) {
		return limit(Budget.CODE_CHECK, request).then(this.emailCodes.verify(body.email(), body.code()))
			.flatMap(verified -> this.auth.completeSignIn(
					new SignInIdentity(Provider.EMAIL, verified.email(), verified.email(), true), body.device(),
					verified.maySignUp()));
	}

	@Operation(summary = "Sign in with Google", description = "Verifies a Google ID token (signature, issuer, audience, expiry, verified email), finds, links or creates the user, registers the device and returns tokens. Limit: 200 per hour per IP.")
	@ApiResponse(responseCode = "200", description = "Signed in: token pair, user and device.", content = @Content(schema = @Schema(implementation = SignInResult.class)))
	@ApiResponse(responseCode = "400", description = "Invalid request body (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "`/problems/invalid-id-token`: bad, expired or foreign token, or unverified email.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/account-disabled`: the account is disabled.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/device-limit`: the plan's device limit is reached. Lists the active devices and a `pendingSignIn` for `/v1/auth/complete`; no tokens.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "429", description = "`/problems/rate-limited` (with `Retry-After`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@PostMapping("/oauth/google")
	Mono<SignInResult> google(@Valid @RequestBody IdTokenRequest body, ServerHttpRequest request) {
		return limit(Budget.GOOGLE, request).then(this.socialTokens.verifyGoogle(body.idToken()))
			.flatMap(identity -> this.auth.completeSignIn(identity, body.device()));
	}

	@Operation(summary = "Sign in with Apple", description = "Verifies an Apple ID token (signature, issuer, audience, expiry); the email is optional (users may hide it). Finds, links or creates the user, registers the device and returns tokens. Limit: 200 per hour per IP.")
	@ApiResponse(responseCode = "200", description = "Signed in: token pair, user and device.", content = @Content(schema = @Schema(implementation = SignInResult.class)))
	@ApiResponse(responseCode = "400", description = "Invalid request body (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "`/problems/invalid-id-token`: bad, expired or foreign token.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/account-disabled`: the account is disabled.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/device-limit`: the plan's device limit is reached. Lists the active devices and a `pendingSignIn` for `/v1/auth/complete`; no tokens.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "429", description = "`/problems/rate-limited` (with `Retry-After`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@PostMapping("/oauth/apple")
	Mono<SignInResult> apple(@Valid @RequestBody IdTokenRequest body, ServerHttpRequest request) {
		return limit(Budget.APPLE, request).then(this.socialTokens.verifyApple(body.idToken()))
			.flatMap(identity -> this.auth.completeSignIn(identity, body.device()));
	}

	/** Finishes a sign-in that hit the device limit, by removing one of the user's devices. */
	@Operation(summary = "Finish a sign-in by removing a device", description = "After a 409 `/problems/device-limit`: revokes the chosen device and its refresh tokens, registers the new device and returns tokens, without signing in again. Limit: 30 per hour per IP.")
	@ApiResponse(responseCode = "200", description = "Signed in: token pair, user and device.", content = @Content(schema = @Schema(implementation = SignInResult.class)))
	@ApiResponse(responseCode = "400", description = "Invalid request body (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "`/problems/invalid-pending-sign-in`: unknown, used or expired `pendingSignIn`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/account-disabled`: the account is disabled.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/device-not-found`: not an active device of this user; the `pendingSignIn` stays usable.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/device-limit`: still at the limit (another device signed in meanwhile); carries a new `pendingSignIn`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "429", description = "`/problems/rate-limited` (with `Retry-After`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@PostMapping("/complete")
	Mono<SignInResult> complete(@Valid @RequestBody CompleteRequest body, ServerHttpRequest request) {
		return limit(Budget.COMPLETE, request).then(this.auth.completeAfterRemoval(body.pendingSignIn(), body.removeDeviceId()));
	}

	@Operation(summary = "Refresh the token pair", description = "Uses up the refresh token and returns a new pair with the user's current plan. Reusing a used token revokes that device's whole token family.")
	@ApiResponse(responseCode = "200", description = "New token pair.", content = @Content(schema = @Schema(implementation = SignInResult.class)))
	@ApiResponse(responseCode = "400", description = "Invalid request body (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "`/problems/invalid-refresh-token` (unknown, expired or revoked) or `/problems/token-reused` (family revoked).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/account-disabled`: the account is disabled.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@PostMapping("/refresh")
	Mono<SignInResult> refresh(@Valid @RequestBody RefreshRequest body) {
		return this.auth.refresh(body.refreshToken());
	}

	/** Needs an access token (see SecurityConfig); revokes the calling device, freeing its slot. */
	@Operation(summary = "Log out this device", description = "Revokes the calling device and its refresh tokens (same as deleting it), freeing its device slot. The access token stops working immediately.")
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@ApiResponse(responseCode = "204", description = "Logged out.", content = @Content)
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@PostMapping("/logout")
	Mono<ResponseEntity<Void>> logout(@AuthenticationPrincipal CurrentPrincipal principal) {
		return this.auth.logout(principal.userId(), principal.deviceId()).thenReturn(ResponseEntity.noContent().build());
	}

	private Mono<Void> limit(Budget budget, ServerHttpRequest request) {
		return this.rateLimiter.check(budget.keyPrefix + this.clientIp.of(request), budget.perHour, HOUR);
	}

}
