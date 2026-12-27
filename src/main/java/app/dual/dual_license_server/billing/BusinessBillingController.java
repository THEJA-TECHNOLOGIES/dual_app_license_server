package app.dual.dual_license_server.billing;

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
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.billing.dto.request.BusinessCheckoutRequest;
import app.dual.dual_license_server.billing.dto.request.ChangePlanRequest;
import app.dual.dual_license_server.billing.dto.request.RefundRequestRequest;
import app.dual.dual_license_server.billing.dto.request.SeatsRequest;
import app.dual.dual_license_server.billing.dto.request.VerifyPaymentRequest;
import app.dual.dual_license_server.billing.dto.response.BusinessBillingResponse;
import app.dual.dual_license_server.billing.dto.response.CheckoutResponse;
import app.dual.dual_license_server.billing.dto.response.SeatChangeResponse;
import app.dual.dual_license_server.common.OpenApiConfig;
import app.dual.dual_license_server.common.ProblemDoc;
import app.dual.dual_license_server.common.security.CurrentPrincipal;

/** A Business's Razorpay subscription (quantity = seats), for its Owner and Billing members. */
@RestController
@RequestMapping("/v1/business/billing")
@RequiredArgsConstructor
@Tag(name = "Business")
public class BusinessBillingController {

	private final SubscriptionService subscriptions;

	private final RefundService refunds;

	@Operation(summary = "Get Business billing", description = "Plan, seats, subscription, the latest payments with their invoice links, billing email and GSTIN (read-only here), and Razorpay's page to update the payment method. OWNER, BILLING.")
	@ApiResponse(responseCode = "200", description = "Business billing.")
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/business-role-required` (allowed: OWNER, BILLING).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@GetMapping
	Mono<BusinessBillingResponse> getBusinessBilling(@AuthenticationPrincipal CurrentPrincipal principal) {
		return this.subscriptions.businessBillingView(principal.userId());
	}

	@Operation(summary = "Start a Business checkout", description = "Razorpay subscription with quantity = seats (per-seat price for the Business's country, else US). Seats at least the larger of the plan's minimum (`limits.includedSeats`) and those in use, else 400 on `seats`. A HALTED subscription is cancelled first. OWNER, BILLING; at most 10 per hour.")
	@ApiResponse(responseCode = "200", description = "Values for Razorpay Checkout.")
	@ApiResponse(responseCode = "400", description = "Invalid request body (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/business-role-required` (allowed: OWNER, BILLING).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/no-price`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/already-subscribed`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "429", description = "`/problems/rate-limited`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "502", description = "`/problems/payment-provider-error` with Razorpay's description.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PostMapping("/subscription")
	Mono<CheckoutResponse> startBusinessCheckout(@AuthenticationPrincipal CurrentPrincipal principal,
			@Valid @RequestBody BusinessCheckoutRequest body) {
		return this.subscriptions.businessCheckout(principal.userId(), body);
	}

	@Operation(summary = "Verify a Business payment", description = "Checks Razorpay Checkout's signature; the plan and seats apply to the Business and every member at once. OWNER, BILLING.")
	@ApiResponse(responseCode = "200", description = "Business billing.")
	@ApiResponse(responseCode = "400", description = "`/problems/invalid-payment-signature`, or an invalid body (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/business-role-required` (allowed: OWNER, BILLING).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/no-subscription`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/subscription-not-active`: this subscription was halted, cancelled or has ended.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "502", description = "`/problems/payment-provider-error` with Razorpay's description.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PostMapping("/verify")
	Mono<BusinessBillingResponse> verifyBusinessPayment(@AuthenticationPrincipal CurrentPrincipal principal,
			@Valid @RequestBody VerifyPaymentRequest body) {
		return this.subscriptions.businessVerify(principal.userId(), body);
	}

	@Operation(summary = "Change seats", description = "With a card, more seats apply now (APPLIED) and fewer at the end of the paid period (SCHEDULED). With UPI or a bank mandate Razorpay needs a new approval (APPROVAL_NEEDED): open Checkout with `checkout`, which charges extra seats for the rest of the paid period, then call verify; more seats apply on approval, fewer at the end of the paid period, and nothing changes if it isn't approved within 24 hours. A new request replaces one still waiting. Seats at least the larger of the plan's minimum (`limits.includedSeats`) and those in use, else 400 on `seats`. OWNER, BILLING. Audited `seats.add` or `seats.remove`.")
	@ApiResponse(responseCode = "200", description = "What changed, or the Checkout values to approve it with.")
	@ApiResponse(responseCode = "400", description = "Invalid request body (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/business-role-required` (allowed: OWNER, BILLING).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/no-subscription`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/subscription-not-active`: with UPI or a bank mandate, the last payment failed or the subscription was cancelled.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "429", description = "`/problems/rate-limited`: at most 10 approvals and checkouts per hour.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "502", description = "`/problems/payment-provider-error` with Razorpay's description.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PostMapping("/seats")
	Mono<SeatChangeResponse> changeBusinessSeats(@AuthenticationPrincipal CurrentPrincipal principal,
			@Valid @RequestBody SeatsRequest body) {
		return this.subscriptions.businessSeats(principal.userId(), body.seats());
	}

	@Operation(summary = "Change the Business plan", description = "An upgrade applies now, a downgrade at the end of the paid period. The current seats must reach the new plan's minimum (`limits.includedSeats`) and those in use, else 400 on `seats`: add seats first. OWNER, BILLING.")
	@ApiResponse(responseCode = "200", description = "Business billing.")
	@ApiResponse(responseCode = "400", description = "Invalid request body (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/business-role-required` (allowed: OWNER, BILLING).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/no-subscription` or `/problems/no-price`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "502", description = "`/problems/payment-provider-error` with Razorpay's description.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PostMapping("/change")
	Mono<BusinessBillingResponse> changeBusinessPlan(@AuthenticationPrincipal CurrentPrincipal principal,
			@Valid @RequestBody ChangePlanRequest body) {
		return this.subscriptions.businessChange(principal.userId(), body);
	}

	@Operation(summary = "Cancel the Business subscription", description = "At the end of the paid period, then the Business moves to business-free; a HALTED subscription is cancelled at once. OWNER, BILLING.")
	@ApiResponse(responseCode = "200", description = "Business billing.")
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/business-role-required` (allowed: OWNER, BILLING).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/no-subscription`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "502", description = "`/problems/payment-provider-error` with Razorpay's description.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PostMapping("/cancel")
	Mono<BusinessBillingResponse> cancelBusinessSubscription(@AuthenticationPrincipal CurrentPrincipal principal) {
		return this.subscriptions.businessCancel(principal.userId());
	}

	@Operation(summary = "Ask for a refund", description = "Emails Theja support, who decide; nothing is refunded by this call. OWNER, BILLING; at most 5 per day per Business. Audited `refund.request`.")
	@ApiResponse(responseCode = "202", description = "Sent to support.")
	@ApiResponse(responseCode = "400", description = "Invalid request body (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/business-role-required` (allowed: OWNER, BILLING).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/payment-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "429", description = "`/problems/rate-limited`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "503", description = "`/problems/email-unavailable`: no support address is set.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PostMapping("/refund-request")
	@ResponseStatus(HttpStatus.ACCEPTED)
	Mono<Void> requestBusinessRefund(@AuthenticationPrincipal CurrentPrincipal principal,
			@Valid @RequestBody RefundRequestRequest body) {
		return this.refunds.request(principal.userId(), body);
	}

}
