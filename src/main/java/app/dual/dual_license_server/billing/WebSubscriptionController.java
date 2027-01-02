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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.billing.dto.request.VerifyPaymentRequest;
import app.dual.dual_license_server.billing.dto.request.WebCancelRequest;
import app.dual.dual_license_server.billing.dto.request.WebHandoffVerifyRequest;
import app.dual.dual_license_server.billing.dto.request.WebPlanChangeRequest;
import app.dual.dual_license_server.billing.dto.request.WebSubscriptionStartRequest;
import app.dual.dual_license_server.billing.dto.request.WebSubscriptionVerifyRequest;
import app.dual.dual_license_server.billing.dto.response.WebHandoffResponse;
import app.dual.dual_license_server.billing.dto.response.WebPlanChangeResponse;
import app.dual.dual_license_server.billing.dto.response.WebPlanQuoteResponse;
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
@Tag(name = "Manage subscription (website)", description = "Personal users. Only `/handoff` takes an access token; `GET`, `/quote`, `/change`, `/payment`, `/cancel` and `/logout` take the session `token` as the Bearer value.")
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

	@Operation(summary = "What a plan costs now", description = "Changes nothing. On Free the full monthly price; for a higher plan the difference for the days left; for a lower one 0.", security = @SecurityRequirement(name = OpenApiConfig.BEARER))
	@ApiResponse(responseCode = "200", description = "The price.")
	@ApiResponse(responseCode = "400", description = "Not a paid Personal plan (`about:blank`, with `errors`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "`/problems/session-expired`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/no-price` or `/problems/no-subscription` (a complimentary plan).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/already-subscribed` (that plan already), `/problems/change-pending` (the last change hasn't started), `/problems/subscription-not-active` (cancelled, or the last payment failed) or `/problems/store-subscription-active`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@GetMapping("/quote")
	Mono<WebPlanQuoteResponse> webPlanQuote(
			@Parameter(hidden = true) @RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization,
			@RequestParam String planCode) {
		return this.web.quote(authorization, planCode);
	}

	@Operation(summary = "Buy or change the plan", description = "Gives what Razorpay Checkout needs to open on the website. A bought or higher plan starts once Razorpay confirms the payment; a lower one is approved there and starts at the next renewal. At most 10 per hour.", security = @SecurityRequirement(name = OpenApiConfig.BEARER))
	@ApiResponse(responseCode = "200", description = "The payment to open.")
	@ApiResponse(responseCode = "400", description = "Not a paid Personal plan (`about:blank`, with `errors`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "`/problems/session-expired`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/no-price` or `/problems/no-subscription` (a complimentary plan).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/already-subscribed` (that plan already), `/problems/change-pending` (the last change hasn't started), `/problems/subscription-not-active` (cancelled, or the last payment failed) or `/problems/store-subscription-active`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "429", description = "`/problems/rate-limited` (with `Retry-After`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "502", description = "`/problems/payment-provider-error`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@PostMapping("/change")
	Mono<WebPlanChangeResponse> changeWebPlan(
			@Parameter(hidden = true) @RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization,
			@Valid @RequestBody WebPlanChangeRequest body) {
		return this.web.change(authorization, body.planCode());
	}

	@Operation(summary = "Confirm the payment made in Razorpay Checkout", description = "Send what Checkout's success handler gave. Safe to repeat, and together with Razorpay's webhook in any order.", security = @SecurityRequirement(name = OpenApiConfig.BEARER))
	@ApiResponse(responseCode = "200", description = "The plan to show now, with `lastPayment`.")
	@ApiResponse(responseCode = "400", description = "`/problems/invalid-payment-signature`, or an invalid body (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "`/problems/session-expired`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/no-subscription`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/subscription-not-active`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "502", description = "`/problems/payment-provider-error`; the plan still starts with Razorpay's webhook.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@PostMapping("/payment")
	Mono<WebSubscriptionResponse> confirmWebPayment(
			@Parameter(hidden = true) @RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization,
			@Valid @RequestBody VerifyPaymentRequest body) {
		return this.web.payment(authorization, body);
	}

	@Operation(summary = "Cancel the subscription", description = "With `refund` (within 7 days of the user's first payment, once per user): the current plan's payment is refunded and that plan ends at once; after an upgrade that is only the upgrade's payment, and the plan before it stays until its paid period ends. Without: no refund, and the plan stays until the paid period ends.", security = @SecurityRequirement(name = OpenApiConfig.BEARER))
	@ApiResponse(responseCode = "200", description = "The plan to show now.")
	@ApiResponse(responseCode = "400", description = "Invalid request body (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "`/problems/session-expired`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/no-subscription`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/refund-already-used`, `/problems/refund-not-available` (7 days passed), `/problems/subscription-not-active` (already cancelled) or `/problems/store-subscription-active`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "502", description = "`/problems/payment-provider-error`; try again, only what is left is refunded.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@PostMapping("/cancel")
	Mono<WebSubscriptionResponse> cancelWebSubscription(
			@Parameter(hidden = true) @RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization,
			@Valid @RequestBody WebCancelRequest body) {
		return this.web.cancel(authorization, body.refund());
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
