package app.dual.dual_license_server.admin;

import java.util.List;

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
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.admin.dto.request.AdminCreatePlanRequest;
import app.dual.dual_license_server.admin.dto.request.AdminLinkPriceRequest;
import app.dual.dual_license_server.admin.dto.request.AdminPlanUpdateRequest;
import app.dual.dual_license_server.admin.dto.request.AdminPriceRequest;
import app.dual.dual_license_server.admin.dto.request.AdminReasonRequest;
import app.dual.dual_license_server.admin.dto.response.AdminPlanChangeResponse;
import app.dual.dual_license_server.admin.dto.response.AdminPlanResponse;
import app.dual.dual_license_server.admin.dto.response.AdminPriceResponse;
import app.dual.dual_license_server.admin.dto.response.PriceCoverageResponse;
import app.dual.dual_license_server.admin.dto.response.RazorpayPlanResponse;
import app.dual.dual_license_server.common.OpenApiConfig;
import app.dual.dual_license_server.common.ProblemDoc;

/** Theja Admin plans and prices. */
@RestController
@RequestMapping("/admin/v1")
@RequiredArgsConstructor
@Tag(name = "Theja Admin")
public class AdminPlanController {

	private final AdminPlanService plans;

	@Operation(summary = "Create a plan (Theja Admin)", description = "Creates a plan in MongoDB with code <edition>_<name> in lowercase. OWNER, with step-up. Audited `plan.create`.")
	@ApiResponse(responseCode = "201", description = "The created plan.")
	@ApiResponse(responseCode = "400", description = "Invalid request body or duplicate plan code (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "`/problems/step-up-required`, or a missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: OWNER).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PostMapping("/plans")
	@ResponseStatus(HttpStatus.CREATED)
	Mono<AdminPlanResponse> createAdminPlan(@AuthenticationPrincipal StaffPrincipal principal,
			@Valid @RequestBody AdminCreatePlanRequest body) {
		return this.plans.create(principal, body);
	}

	@Operation(summary = "List plans (Theja Admin)", description = "Every plan with its limits, as stored. Every role.")
	@ApiResponse(responseCode = "200", description = "The plans.")
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: every role).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@GetMapping("/plans")
	Mono<List<AdminPlanResponse>> listAdminPlans(@AuthenticationPrincipal StaffPrincipal principal) {
		return this.plans.list(principal);
	}

	@Operation(summary = "Edit a plan (Theja Admin)", description = "Name, limits and whether it is offered. Takes effect within a minute everywhere; users get it at their next license or `/v1/me`. Lowering a limit deletes nothing. OWNER, with step-up. Audited `plan.update` with before and after.")
	@ApiResponse(responseCode = "200", description = "The plan before and after.")
	@ApiResponse(responseCode = "400", description = "Invalid request body (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "`/problems/step-up-required`, or a missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: OWNER).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/plan-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PutMapping("/plans/{code}")
	Mono<AdminPlanChangeResponse> updateAdminPlan(@AuthenticationPrincipal StaffPrincipal principal, @PathVariable String code,
			@Valid @RequestBody AdminPlanUpdateRequest body) {
		return this.plans.update(principal, code, body);
	}

	@Operation(summary = "Price coverage (Theja Admin)", description = "For each paid active plan, the regions (those with any price, plus US) and periods without an active price. Every role.")
	@ApiResponse(responseCode = "200", description = "Missing prices per plan.")
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: every role).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@GetMapping("/plans/coverage")
	Mono<List<PriceCoverageResponse>> adminPriceCoverage(@AuthenticationPrincipal StaffPrincipal principal) {
		return this.plans.coverage(principal);
	}

	@Operation(summary = "List a plan's prices (Theja Admin)", description = "Newest first, active or not. OWNER, FINANCE.")
	@ApiResponse(responseCode = "200", description = "The prices.")
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: OWNER, FINANCE).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/plan-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@GetMapping("/plans/{code}/prices")
	Mono<List<AdminPriceResponse>> listAdminPrices(@AuthenticationPrincipal StaffPrincipal principal, @PathVariable String code) {
		return this.plans.prices(principal, code);
	}

	@Operation(summary = "Create a price (Theja Admin)", description = "Creates a Razorpay plan (monthly or yearly, interval 1, notes with plan, region and period) and stores the price with its id. The newest active price for a plan, region and period is the one offered. OWNER, FINANCE, with step-up. Audited `price.create`.")
	@ApiResponse(responseCode = "201", description = "The price.")
	@ApiResponse(responseCode = "400", description = "Invalid request body or a free plan (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "`/problems/step-up-required`, or a missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: OWNER, FINANCE).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/plan-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "502", description = "`/problems/payment-provider-error` with Razorpay's description.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PostMapping("/plans/{code}/prices")
	@ResponseStatus(HttpStatus.CREATED)
	Mono<AdminPriceResponse> createAdminPrice(@AuthenticationPrincipal StaffPrincipal principal, @PathVariable String code,
			@Valid @RequestBody AdminPriceRequest body) {
		return this.plans.createPrice(principal, code, body);
	}

	@Operation(summary = "Link a Razorpay plan as a price (Theja Admin)", description = "For plans made in the Razorpay dashboard: period, currency and amount are read from Razorpay. OWNER, FINANCE, with step-up. Audited `price.link`.")
	@ApiResponse(responseCode = "201", description = "The price.")
	@ApiResponse(responseCode = "400", description = "Invalid request body, a free plan, a plan already linked or not monthly or yearly (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "`/problems/step-up-required`, or a missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: OWNER, FINANCE).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/plan-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "502", description = "`/problems/payment-provider-error` with Razorpay's description.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PostMapping("/plans/{code}/prices/link")
	@ResponseStatus(HttpStatus.CREATED)
	Mono<AdminPriceResponse> linkAdminPrice(@AuthenticationPrincipal StaffPrincipal principal, @PathVariable String code,
			@Valid @RequestBody AdminLinkPriceRequest body) {
		return this.plans.linkPrice(principal, code, body);
	}

	@Operation(summary = "Deactivate a price (Theja Admin)", description = "Hidden from the plan list and new checkouts; existing subscribers keep it. OWNER, FINANCE. Audited `price.deactivate`.")
	@ApiResponse(responseCode = "200", description = "The price.")
	@ApiResponse(responseCode = "400", description = "Invalid request body (`about:blank`, with `errors` per field).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: OWNER, FINANCE).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/price-not-found`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PostMapping("/plans/{code}/prices/{id}/deactivate")
	Mono<AdminPriceResponse> deactivateAdminPrice(@AuthenticationPrincipal StaffPrincipal principal, @PathVariable String code,
			@PathVariable String id, @Valid @RequestBody AdminReasonRequest body) {
		return this.plans.deactivatePrice(principal, code, id, body.reason());
	}

	@Operation(summary = "List unlinked Razorpay plans (Theja Admin)", description = "Plans in the Razorpay account that no price links to yet. OWNER, FINANCE.")
	@ApiResponse(responseCode = "200", description = "The Razorpay plans.")
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: OWNER, FINANCE).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "502", description = "`/problems/payment-provider-error` with Razorpay's description.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@GetMapping("/razorpay/plans")
	Mono<List<RazorpayPlanResponse>> listUnlinkedRazorpayPlans(@AuthenticationPrincipal StaffPrincipal principal) {
		return this.plans.unlinkedRazorpayPlans(principal);
	}

}
