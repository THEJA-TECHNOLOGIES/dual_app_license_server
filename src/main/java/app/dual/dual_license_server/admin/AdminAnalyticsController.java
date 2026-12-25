package app.dual.dual_license_server.admin;

import java.time.LocalDate;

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
import app.dual.dual_license_server.admin.dto.response.AdminDashboardResponse;
import app.dual.dual_license_server.admin.dto.response.AnalyticsResponse;
import app.dual.dual_license_server.admin.dto.response.AnalyticsSnapshotResponse;
import app.dual.dual_license_server.common.OpenApiConfig;
import app.dual.dual_license_server.common.ProblemDoc;
import app.dual.dual_license_server.device.Device;
import app.dual.dual_license_server.user.User;

/** Theja Admin dashboard, analytics and daily snapshots. */
@RestController
@RequestMapping("/admin/v1")
@RequiredArgsConstructor
@Tag(name = "Theja Admin")
public class AdminAnalyticsController {

	private final DailyStatsService dailyStats;

	private final AdminDashboardService dashboard;

	private final AdminAnalyticsService analytics;

	@Operation(summary = "Analytics tab (Theja Admin)", description = "Live numbers are counted from stored rows (reused for up to 5 minutes); day totals come from the nightly `daily_stats` snapshots (the last one in each period). Range at most 400 days, default the last 30. Filters a figure can't use are listed in `ignoredFilters`. Every role. Tabs: `overview`: totalUsers (latest snapshot), newUsers, dau, wau, mau (distinct users over the 1, 7 and 30 days ending `to`), stickiness (dau/mau), payingUsers, conversionToPaid, mrr (now). `growth`: signUps, cumulativeUsers (snapshots), signUpsByMethod (first identity: EMAIL, GOOGLE, APPLE), newBusinesses, membersJoined, usersDisabled (audit `user.disable` and `member.remove`), usersDeleted. `engagement`: activeUsers (dau, wau, mau at each period's last day), activeDevices (snapshots), inactiveUsers30d (as of the latest snapshot day). `devices`: platformMix and appVersions (snapshots), deviceLimitHits, devicesRemoved. `linked-accounts`: linkedAccounts by type and atLimit (snapshots), averagePerPersonalUser, averagePerWorkspace, planLimitHits. `businesses`: byStatus, seats, workspacesPerBusiness (snapshots); overdueInvoices (Businesses in GRACE or RESTRICTED) and businessMrr, both as of now. `revenue`: mrr (now), revenue, arpu (revenue per owner who paid), churnedMrr, renewals, failedRenewals and refunds of the range, conversionByPaymentSource (null); series mrr (from the payments covering each period's last day), revenue, newPaidOwners, churnedPaidOwners and refunds. Money is in paise (INR), counts only Razorpay, and is null for SUPPORT and VIEWER. `funnel`: users who signed up in the range: signedUp, addedLinkedAccount, hitLimit, openedUpgrade, payingNow (count and percent of signedUp). `retention`: cohorts by sign-up week (always weeks): users, and the share active exactly 1, 7, 30 and 90 days after sign-up (null until that day has come); paid null.")
	@ApiResponse(responseCode = "200", description = "The tab.")
	@ApiResponse(responseCode = "400", description = "Unknown tab, bad `groupBy`, `from` after `to` or a range over 400 days (`about:blank`, with `errors`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: every role).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@GetMapping("/analytics/{tab}")
	Mono<AnalyticsResponse> adminAnalytics(@AuthenticationPrincipal StaffPrincipal principal,
			@Parameter(description = "overview, growth, engagement, devices, linked-accounts, businesses, revenue, funnel or retention.") @PathVariable String tab,
			@Parameter(description = "First IST day (inclusive); default 29 days before `to`.", example = "2026-11-20") @RequestParam(required = false) LocalDate from,
			@Parameter(description = "Last IST day (inclusive); default today.", example = "2026-12-19") @RequestParam(required = false) LocalDate to,
			@Parameter(description = "`day` (default), `week` or `month`.") @RequestParam(required = false) String groupBy,
			@Parameter(description = "Only this edition (rows without one are Personal).") @RequestParam(required = false) User.Edition edition,
			@Parameter(description = "Only users on this plan code (user-based counts).") @RequestParam(required = false) String plan,
			@Parameter(description = "Only this platform (activity, devices, events).") @RequestParam(required = false) Device.Platform platform) {
		return this.analytics.tab(principal, tab, from, to, groupBy, edition, plan, platform);
	}

	@Operation(summary = "Export an analytics tab as CSV (Theja Admin)", description = "The same tab and filters as `GET /admin/v1/analytics/{tab}`, one row per number: `section,period,key,value` (metrics have an empty period). Audited `analytics.export`. OWNER only.")
	@ApiResponse(responseCode = "200", description = "CSV file.", content = @Content(mediaType = "text/csv", schema = @Schema(type = "string")))
	@ApiResponse(responseCode = "400", description = "Unknown tab, bad `groupBy`, `from` after `to` or a range over 400 days (`about:blank`, with `errors`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: OWNER).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@GetMapping(path = "/analytics/export", produces = "text/csv")
	Mono<ResponseEntity<String>> adminAnalyticsExport(@AuthenticationPrincipal StaffPrincipal principal,
			@Parameter(description = "The tab to export.") @RequestParam String tab,
			@Parameter(description = "First IST day (inclusive); default 29 days before `to`.", example = "2026-11-20") @RequestParam(required = false) LocalDate from,
			@Parameter(description = "Last IST day (inclusive); default today.", example = "2026-12-19") @RequestParam(required = false) LocalDate to,
			@Parameter(description = "`day` (default), `week` or `month`.") @RequestParam(required = false) String groupBy,
			@Parameter(description = "Only this edition (rows without one are Personal).") @RequestParam(required = false) User.Edition edition,
			@Parameter(description = "Only users on this plan code (user-based counts).") @RequestParam(required = false) String plan,
			@Parameter(description = "Only this platform (activity, devices, events).") @RequestParam(required = false) Device.Platform platform) {
		return this.analytics.export(principal, tab, from, to, groupBy, edition, plan, platform)
			.map(csv -> ResponseEntity.ok()
				.header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"analytics-" + tab + ".csv\"")
				.body(csv));
	}

	@Operation(summary = "Dashboard (Theja Admin)", description = "Personal and Business at a glance (users, sign-ups today and in the last 7 IST days, active today, active app devices, paying users by plan; Businesses by status and seats), the five most failing domains of the last 24 hours and today's device-limit and plan-limit hits. Counted live, reused for up to 5 minutes. `money` is for OWNER and FINANCE. Every role.")
	@ApiResponse(responseCode = "200", description = "The dashboard.")
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: every role).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@GetMapping("/dashboard")
	Mono<AdminDashboardResponse> adminDashboard(@AuthenticationPrincipal StaffPrincipal principal) {
		return this.dashboard.dashboard(principal);
	}

	@Operation(summary = "Write today's snapshot now (Theja Admin)", description = "Records today's totals in `daily_stats` now, marked `partial` (the nightly write replaces it), for testing. Audited `analytics.snapshot`. OWNER only.")
	@ApiResponse(responseCode = "200", description = "The snapshot written.")
	@ApiResponse(responseCode = "400", description = "Invalid request (`about:blank`, with `errors` per field), e.g. a missing or short `reason`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid admin access token (`about:blank`).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/admin-role-required` (allowed: OWNER).", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PostMapping("/analytics/snapshot")
	Mono<AnalyticsSnapshotResponse> adminAnalyticsSnapshot(@AuthenticationPrincipal StaffPrincipal principal,
			@Valid @RequestBody AdminReasonRequest body) {
		return this.dailyStats.snapshotNow(principal, body.reason());
	}

}
