package app.dual.dual_license_server.admin;

import java.time.Instant;
import java.util.List;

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
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.admin.dto.request.AdminReasonRequest;
import app.dual.dual_license_server.admin.dto.request.RefundPaymentRequest;
import app.dual.dual_license_server.admin.dto.response.AdminBillingEventPageResponse;
import app.dual.dual_license_server.admin.dto.response.AdminBillingEventResponse;
import app.dual.dual_license_server.admin.dto.response.AdminPaymentPageResponse;
import app.dual.dual_license_server.admin.dto.response.AdminRefundResponse;
import app.dual.dual_license_server.admin.dto.response.AdminSubscriptionPageResponse;
import app.dual.dual_license_server.billing.Subscription;
import app.dual.dual_license_server.common.OpenApiConfig;
import app.dual.dual_license_server.common.ProblemDoc;

/** Theja Admin money: subscriptions, payments, refunds and billing events. */
@RestController
@RequestMapping("/admin/v1")
@RequiredArgsConstructor
@Tag(name = "Theja Admin")
public class AdminBillingController {

	private final AdminBillingService billing;

	@Operation(summary = "List subscriptions (Theja Admin)", description = "Razorpay, RevenueCat and complimentary subscriptions, newest first. Checkouts never paid (CREATED) are listed only with `status=CREATED`. Every role.")
	@ApiResponse(responseCode = "200", description = "A page of subscriptions and the total.")
	@ApiResponse(responseCode = "400", description = "Invalid request (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: every role).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@GetMapping("/subscriptions")
	Mono<AdminSubscriptionPageResponse> listAdminSubscriptions(@AuthenticationPrincipal StaffPrincipal principal,
			@Parameter(description = "RAZORPAY, REVENUECAT or COMPLIMENTARY.") @RequestParam(required = false) Subscription.Source source,
			@Parameter(description = "A subscription status.") @RequestParam(required = false) Subscription.Status status,
			@Parameter(description = "USER or BUSINESS.") @RequestParam(required = false) Subscription.OwnerType ownerType,
			@Parameter(description = "A user or Business id.") @RequestParam(required = false) String ownerId,
			@Parameter(description = "Page, from 0.") @RequestParam(defaultValue = "0") int page,
			@Parameter(description = "Page size, 1 to 100.") @RequestParam(defaultValue = "50") int size) {
		return this.billing.subscriptions(principal, source, status, ownerType, ownerId, page, size);
	}

	@Operation(summary = "List payments (Theja Admin)", description = "Razorpay charges, newest first, with what was refunded so far. Store payments are not recorded here. Every role.")
	@ApiResponse(responseCode = "200", description = "A page of payments and the total.")
	@ApiResponse(responseCode = "400", description = "Invalid request (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: every role).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@GetMapping("/payments")
	Mono<AdminPaymentPageResponse> listAdminPayments(@AuthenticationPrincipal StaffPrincipal principal,
			@Parameter(description = "USER or BUSINESS.") @RequestParam(required = false) Subscription.OwnerType ownerType,
			@Parameter(description = "A user or Business id.") @RequestParam(required = false) String ownerId,
			@Parameter(description = "Razorpay's status, e.g. `captured` or `failed`.") @RequestParam(required = false) String status,
			@Parameter(description = "Paid from (inclusive).") @RequestParam(required = false) Instant from,
			@Parameter(description = "Paid to (exclusive).") @RequestParam(required = false) Instant to,
			@Parameter(description = "Page, from 0.") @RequestParam(defaultValue = "0") int page,
			@Parameter(description = "Page size, 1 to 100.") @RequestParam(defaultValue = "50") int size) {
		return this.billing.payments(principal, ownerType, ownerId, status, from, to, page, size);
	}

	@Operation(summary = "Payments as CSV (Theja Admin)", description = "Every payment matching the filters of the list, amounts in rupees. Audited `payments.export`. OWNER, FINANCE.")
	@ApiResponse(responseCode = "200", description = "The CSV file.")
	@ApiResponse(responseCode = "400", description = "Invalid request (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: OWNER, FINANCE).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@GetMapping(value = "/payments.csv", produces = "text/csv")
	Mono<ResponseEntity<String>> exportAdminPayments(@AuthenticationPrincipal StaffPrincipal principal,
			@Parameter(description = "USER or BUSINESS.") @RequestParam(required = false) Subscription.OwnerType ownerType,
			@Parameter(description = "A user or Business id.") @RequestParam(required = false) String ownerId,
			@Parameter(description = "Razorpay's status, e.g. `captured` or `failed`.") @RequestParam(required = false) String status,
			@Parameter(description = "Paid from (inclusive).") @RequestParam(required = false) Instant from,
			@Parameter(description = "Paid to (exclusive).") @RequestParam(required = false) Instant to) {
		return this.billing.paymentsCsv(principal, ownerType, ownerId, status, from, to)
			.map(csv -> ResponseEntity.ok()
				.header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"payments.csv\"")
				.body(csv));
	}

	@Operation(summary = "Refund a payment (Theja Admin)", description = "Refunds a captured Razorpay payment, fully or partly, at once. The refund is PENDING until Razorpay confirms it, then the payer is emailed. Once the whole payment is refunded and it is the latest charge of a subscription that is ACTIVE, PENDING or HALTED, the subscription is cancelled at once and its plan ends (`planEnded`); if Razorpay can't cancel it then, `razorpayCancelPending` is true and it is retried hourly. A partial refund, or a refund of an older charge, leaves the subscription as it is. If Razorpay later reports the refund as failed, the plan stays ended (audited `payment.refund-failed`). Step-up. After a 502 check the refunds of the payment before trying again: a refund that timed out may still arrive. Audited `payment.refund`. OWNER, FINANCE.")
	@ApiResponse(responseCode = "200", description = "The refund.")
	@ApiResponse(responseCode = "400", description = "Invalid request (`about:blank`, with `errors` per field): e.g. `amount` is not whole rupees or more than what is left.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "`/problems/step-up-required`, or a missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: OWNER, FINANCE).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/payment-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/payment-not-refundable` (not captured, or fully refunded) or `/problems/store-refund-only`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "429", description = "`/problems/rate-limited` (with `Retry-After`), or `/problems/too-many-attempts` (5 wrong emailed codes).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "502", description = "`/problems/payment-provider-error`: Razorpay refused or could not be reached; nothing is stored.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PostMapping("/payments/{id}/refund")
	Mono<AdminRefundResponse> refundAdminPayment(@AuthenticationPrincipal StaffPrincipal principal, @PathVariable String id,
			@Valid @RequestBody RefundPaymentRequest body) {
		return this.billing.refund(principal, id, body);
	}

	@Operation(summary = "Refunds of a payment (Theja Admin)", description = "Newest first, refunds made in the Razorpay dashboard included. Every role.")
	@ApiResponse(responseCode = "200", description = "The refunds.")
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: every role).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/payment-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@GetMapping("/payments/{id}/refunds")
	Mono<List<AdminRefundResponse>> listAdminPaymentRefunds(@AuthenticationPrincipal StaffPrincipal principal, @PathVariable String id) {
		return this.billing.refunds(principal, id);
	}

	@Operation(summary = "List billing events (Theja Admin)", description = "Webhook events of Razorpay and RevenueCat, newest first. `payload` is null except for OWNER and FINANCE. Every role.")
	@ApiResponse(responseCode = "200", description = "A page of events and the total.")
	@ApiResponse(responseCode = "400", description = "Invalid request (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: every role).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@GetMapping("/billing-events")
	Mono<AdminBillingEventPageResponse> listAdminBillingEvents(@AuthenticationPrincipal StaffPrincipal principal,
			@Parameter(description = "RAZORPAY or REVENUECAT.") @RequestParam(required = false) Subscription.Source source,
			@Parameter(description = "`true`: only events that failed; `false`: only the others.") @RequestParam(required = false) Boolean failed,
			@Parameter(description = "The provider's event type, e.g. `subscription.charged`.") @RequestParam(required = false) String type,
			@Parameter(description = "Page, from 0.") @RequestParam(defaultValue = "0") int page,
			@Parameter(description = "Page size, 1 to 100.") @RequestParam(defaultValue = "50") int size) {
		return this.billing.events(principal, source, failed, type, page, size);
	}

	@Operation(summary = "Retry a billing event (Theja Admin)", description = "Processes an unprocessed event again now, as the hourly job does. The answer shows the result: `processedAt`, or `error` when it failed again. Audited `billing-event.retry`. OWNER, FINANCE.")
	@ApiResponse(responseCode = "200", description = "The event after the retry.")
	@ApiResponse(responseCode = "400", description = "Invalid request (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: OWNER, FINANCE).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/billing-event-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "409", description = "`/problems/billing-event-processed`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PostMapping("/billing-events/{id}/retry")
	Mono<AdminBillingEventResponse> retryAdminBillingEvent(@AuthenticationPrincipal StaffPrincipal principal, @PathVariable String id,
			@Valid @RequestBody AdminReasonRequest body) {
		return this.billing.retry(principal, id, body.reason());
	}

}
