package app.dual.dual_license_server.admin;

import java.time.Instant;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.admin.dto.request.SiteSupportRequest;
import app.dual.dual_license_server.admin.dto.response.SiteHealthDomainResponse;
import app.dual.dual_license_server.admin.dto.response.SiteHealthResponse;
import app.dual.dual_license_server.common.OpenApiConfig;
import app.dual.dual_license_server.common.ProblemDoc;
import app.dual.dual_license_server.device.Device;
import app.dual.dual_license_server.report.dto.response.SiteSupportResponse;

/** Theja Admin site health (sites failing in Dual App) and site support entries. */
@RestController
@RequestMapping("/admin/v1")
@RequiredArgsConstructor
@Tag(name = "Theja Admin")
public class AdminSiteHealthController {

	private final SiteHealthService siteHealth;

	@Operation(summary = "Site health (Theja Admin)", description = "Failure reports per domain in the window (by receipt; default the last 7 days, at most 90), most reported first, at most 200 domains: count, distinct users, by kind and platform, top app versions, last seen and the site support status. Every role.")
	@ApiResponse(responseCode = "200", description = "The domains.")
	@ApiResponse(responseCode = "400", description = "`from` not before `to`, or a window over 90 days (`about:blank`, with `errors`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: every role).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@GetMapping("/site-health")
	Mono<SiteHealthResponse> adminSiteHealth(@AuthenticationPrincipal StaffPrincipal principal,
			@Parameter(description = "Start (inclusive), ISO-8601.") @RequestParam(required = false) Instant from,
			@Parameter(description = "End (exclusive), ISO-8601; default now.") @RequestParam(required = false) Instant to,
			@RequestParam(required = false) Device.Platform platform,
			@Parameter(description = "Only this app version.") @RequestParam(required = false) String appVersion) {
		return this.siteHealth.list(principal, from, to, platform, appVersion);
	}

	@Operation(summary = "Site health of one domain (Theja Admin)", description = "Totals and breakdowns, a daily trend (IST days) and the latest 20 reports (no user). Every role.")
	@ApiResponse(responseCode = "200", description = "The domain's health.")
	@ApiResponse(responseCode = "400", description = "`from` not before `to`, or a window over 90 days (`about:blank`, with `errors`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: every role).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@GetMapping("/site-health/{domain}")
	Mono<SiteHealthDomainResponse> adminSiteHealthDomain(@AuthenticationPrincipal StaffPrincipal principal, @PathVariable String domain,
			@Parameter(description = "Start (inclusive), ISO-8601.") @RequestParam(required = false) Instant from,
			@Parameter(description = "End (exclusive), ISO-8601; default now.") @RequestParam(required = false) Instant to) {
		return this.siteHealth.domain(principal, domain, from, to);
	}

	@Operation(summary = "Set site support (Theja Admin)", description = "Creates or replaces the entry for exactly one of a linked account type or a domain; the apps read them at `GET /v1/site-support`. OWNER, SUPPORT. Audited `site-support.update`.")
	@ApiResponse(responseCode = "200", description = "The entry.")
	@ApiResponse(responseCode = "400", description = "Invalid body, or not exactly one of `type` and `domain` (`about:blank`, with `errors`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: OWNER, SUPPORT).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PutMapping("/site-support")
	Mono<SiteSupportResponse> putAdminSiteSupport(@AuthenticationPrincipal StaffPrincipal principal,
			@Valid @RequestBody SiteSupportRequest body) {
		return this.siteHealth.upsert(principal, body);
	}

}
