package app.dual.dual_license_server.auth;

import java.time.Duration;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.springframework.http.ResponseEntity;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.common.ClientIp;
import app.dual.dual_license_server.common.ratelimit.RateLimiter;
import app.dual.dual_license_server.common.security.CurrentPrincipal;
import app.dual.dual_license_server.device.DeviceInfo;
import app.dual.dual_license_server.user.Identity.Provider;

/** Public sign-in endpoints. Codes, ID tokens and pending values are never logged or echoed. */
@RestController
@RequestMapping("/v1/auth")
public class AuthController {

	public record EmailStartRequest(@NotBlank @Email @Size(max = 254) String email) {
	}

	public record EmailVerifyRequest(@NotBlank @Email @Size(max = 254) String email,
			@NotBlank @Pattern(regexp = "\\d{6}") String code, @NotNull @Valid DeviceInfo device) {

		@Override
		public String toString() {
			return "EmailVerifyRequest[device=" + this.device + "]";
		}

	}

	public record IdTokenRequest(@NotBlank @Size(max = 8192) String idToken, @NotNull @Valid DeviceInfo device) {

		@Override
		public String toString() {
			return "IdTokenRequest[device=" + this.device + "]";
		}

	}

	public record CompleteRequest(@NotBlank @Size(max = 128) String pendingSignIn,
			@NotBlank @Size(max = 64) String removeDeviceId) {

		@Override
		public String toString() {
			return "CompleteRequest[removeDeviceId=" + this.removeDeviceId + "]";
		}

	}

	public record RefreshRequest(@NotBlank @Size(max = 128) String refreshToken) {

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
	@PostMapping("/email/start")
	Mono<ResponseEntity<Void>> startEmail(@Valid @RequestBody EmailStartRequest body, ServerHttpRequest request) {
		return this.emailCodes.start(body.email(), this.clientIp.of(request))
			.thenReturn(ResponseEntity.accepted().build());
	}

	@PostMapping("/email/verify")
	Mono<SignInResult> verifyEmail(@Valid @RequestBody EmailVerifyRequest body, ServerHttpRequest request) {
		return limit(Budget.CODE_CHECK, request).then(this.emailCodes.verify(body.email(), body.code()))
			.flatMap(email -> this.auth.completeSignIn(new SignInIdentity(Provider.EMAIL, email, email, true),
					body.device()));
	}

	@PostMapping("/oauth/google")
	Mono<SignInResult> google(@Valid @RequestBody IdTokenRequest body, ServerHttpRequest request) {
		return limit(Budget.GOOGLE, request).then(this.socialTokens.verifyGoogle(body.idToken()))
			.flatMap(identity -> this.auth.completeSignIn(identity, body.device()));
	}

	@PostMapping("/oauth/apple")
	Mono<SignInResult> apple(@Valid @RequestBody IdTokenRequest body, ServerHttpRequest request) {
		return limit(Budget.APPLE, request).then(this.socialTokens.verifyApple(body.idToken()))
			.flatMap(identity -> this.auth.completeSignIn(identity, body.device()));
	}

	/** Finishes a sign-in that hit the device limit, by removing one of the user's devices. */
	@PostMapping("/complete")
	Mono<SignInResult> complete(@Valid @RequestBody CompleteRequest body, ServerHttpRequest request) {
		return limit(Budget.COMPLETE, request).then(this.auth.completeAfterRemoval(body.pendingSignIn(), body.removeDeviceId()));
	}

	@PostMapping("/refresh")
	Mono<SignInResult> refresh(@Valid @RequestBody RefreshRequest body) {
		return this.auth.refresh(body.refreshToken());
	}

	/** Needs an access token (see SecurityConfig); revokes the calling device, freeing its slot. */
	@PostMapping("/logout")
	Mono<ResponseEntity<Void>> logout(@AuthenticationPrincipal CurrentPrincipal principal) {
		return this.auth.logout(principal.userId(), principal.deviceId()).thenReturn(ResponseEntity.noContent().build());
	}

	private Mono<Void> limit(Budget budget, ServerHttpRequest request) {
		return this.rateLimiter.check(budget.keyPrefix + this.clientIp.of(request), budget.perHour, HOUR);
	}

}
