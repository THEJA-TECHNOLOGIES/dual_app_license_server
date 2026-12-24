package app.dual.dual_license_server.billing;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.billing.dto.request.ChangePlanRequest;
import app.dual.dual_license_server.billing.dto.request.CheckoutRequest;
import app.dual.dual_license_server.billing.dto.request.VerifyPaymentRequest;
import app.dual.dual_license_server.billing.dto.response.CheckoutResponse;
import app.dual.dual_license_server.billing.dto.response.SubscriptionResponse;
import app.dual.dual_license_server.common.OpenApiConfig;
import app.dual.dual_license_server.common.ProblemDoc;
import app.dual.dual_license_server.common.security.CurrentPrincipal;

/** Personal Razorpay subscriptions on desktop and the web. */
@RestController
@RequestMapping("/v1/billing")
@RequiredArgsConstructor
@Tag(name = "Billing", description = "Plans and Razorpay subscriptions. Mobile apps buy through the stores instead.")
public class BillingController {

	private final SubscriptionService subscriptions;

	@Operation(summary = "Start a Razorpay checkout", description = "Personal users. Picks the region's newest price, else the US price, and creates a Razorpay subscription (120 monthly or 10 yearly charges). A HALTED subscription is cancelled first. At most 10 per hour.")
	@ApiResponse(responseCode = "200", description = "Values for Razorpay Checkout.")
	@ApiResponse(responseCode = "400", description = "Invalid request body (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/personal-only` (Business users pay through their Business).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/no-price` (no price for this plan and period).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/already-subscribed` (with `source`), or `/problems/store-subscription-active` (an App Store or Google Play subscription is active).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "429", description = "`/problems/rate-limited`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "502", description = "`/problems/payment-provider-error` with Razorpay's description.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PostMapping("/razorpay/subscriptions")
	Mono<CheckoutResponse> startCheckout(@AuthenticationPrincipal CurrentPrincipal principal, @Valid @RequestBody CheckoutRequest body) {
		return this.subscriptions.personalCheckout(principal.userId(), body);
	}

	@Operation(summary = "Verify a Razorpay payment", description = "Checks Razorpay Checkout's signature and applies the plan at once. Safe to repeat; the webhook confirms later.")
	@ApiResponse(responseCode = "200", description = "The subscription.")
	@ApiResponse(responseCode = "400", description = "`/problems/invalid-payment-signature`, or an invalid body (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/personal-only` (Business users pay through their Business).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/no-subscription`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/subscription-not-active`: this subscription was halted, cancelled or has ended.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "502", description = "`/problems/payment-provider-error` with Razorpay's description.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PostMapping("/razorpay/verify")
	Mono<SubscriptionResponse> verifyPayment(@AuthenticationPrincipal CurrentPrincipal principal,
			@Valid @RequestBody VerifyPaymentRequest body) {
		return this.subscriptions.personalVerify(principal.userId(), body);
	}

	@Operation(summary = "Cancel the subscription", description = "At the end of the paid period (the plan stays until then); a HALTED subscription is cancelled at once.")
	@ApiResponse(responseCode = "200", description = "The subscription.")
	@ApiResponse(responseCode = "204", description = "Cancelled; no paid period left.", content = @Content)
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/personal-only` (Business users pay through their Business).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/no-subscription`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "502", description = "`/problems/payment-provider-error` with Razorpay's description.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PostMapping("/razorpay/cancel")
	Mono<ResponseEntity<SubscriptionResponse>> cancelSubscription(@AuthenticationPrincipal CurrentPrincipal principal) {
		return this.subscriptions.personalCancel(principal.userId()).map(ResponseEntity::ok)
			.defaultIfEmpty(ResponseEntity.noContent().build());
	}

	@Operation(summary = "Change plan or period", description = "An upgrade (higher plan, or monthly to yearly) applies now, a downgrade at the end of the paid period; the change shows once Razorpay confirms it.")
	@ApiResponse(responseCode = "200", description = "The subscription as it is now.")
	@ApiResponse(responseCode = "400", description = "Invalid request body (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/personal-only` (Business users pay through their Business).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/no-subscription` or `/problems/no-price`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "502", description = "`/problems/payment-provider-error` with Razorpay's description.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PostMapping("/razorpay/change")
	Mono<SubscriptionResponse> changePlan(@AuthenticationPrincipal CurrentPrincipal principal, @Valid @RequestBody ChangePlanRequest body) {
		return this.subscriptions.personalChange(principal.userId(), body);
	}

	@Operation(summary = "Get the subscription", description = "The caller's current subscription, from any source.")
	@ApiResponse(responseCode = "200", description = "The subscription.")
	@ApiResponse(responseCode = "204", description = "No subscription.", content = @Content)
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@GetMapping("/subscription")
	Mono<ResponseEntity<SubscriptionResponse>> getSubscription(@AuthenticationPrincipal CurrentPrincipal principal) {
		return this.subscriptions.personalSubscription(principal.userId()).map(ResponseEntity::ok)
			.defaultIfEmpty(ResponseEntity.noContent().build());
	}

	@Operation(summary = "Sync a store purchase", description = "Personal users, right after a purchase or restore in the app: refreshes the caller from RevenueCat and answers like `GET /v1/billing/subscription`. At most 20 per hour.")
	@ApiResponse(responseCode = "200", description = "The subscription.")
	@ApiResponse(responseCode = "204", description = "No subscription.", content = @Content)
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/personal-only` (Business users pay through their Business).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "429", description = "`/problems/rate-limited`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "502", description = "`/problems/payment-provider-error` (RevenueCat could not be read; nothing changed).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PostMapping("/revenuecat/sync")
	Mono<ResponseEntity<SubscriptionResponse>> syncStorePurchase(@AuthenticationPrincipal CurrentPrincipal principal) {
		return this.subscriptions.revenueCatSync(principal.userId()).map(ResponseEntity::ok)
			.defaultIfEmpty(ResponseEntity.noContent().build());
	}

}
