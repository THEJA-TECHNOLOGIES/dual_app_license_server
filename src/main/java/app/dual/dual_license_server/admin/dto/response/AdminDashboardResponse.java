package app.dual.dual_license_server.admin.dto.response;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Theja Admin home: Personal and Business at a glance, latest problems, and money (null until billing).")
public record AdminDashboardResponse(Instant generatedAt, Edition personal, BusinessEdition business, LatestProblems latestProblems,
		@Schema(description = "OWNER and FINANCE only (null for other roles); every field is null until billing exists.", nullable = true) Money money) {

	/**
	 * @param usersTotal users not deleted
	 * @param newToday sign-ups since midnight IST
	 * @param newLast7Days sign-ups in the last 7 IST days, today included
	 * @param dau users active today (IST)
	 * @param activeAppDevices signed-in app devices (console sessions not counted)
	 * @param payingUsersByPlan active users on a plan other than free and business-free
	 */
	public record Edition(long usersTotal, long newToday, long newLast7Days, long dau, long activeAppDevices,
			Map<String, Long> payingUsersByPlan) {
	}

	@Schema(description = "As `personal`, plus Businesses by status and seats.")
	public record BusinessEdition(long usersTotal, long newToday, long newLast7Days, long dau, long activeAppDevices,
			Map<String, Long> payingUsersByPlan, Map<String, Long> businessesByStatus, long seatsBought, long seatsUsed) {
	}

	/**
	 * @param failingDomains the five domains with the most failure reports in the last 24 hours
	 * @param deviceLimitHitsToday users who hit their device limit today (IST)
	 * @param planLimitHitsToday users who hit a plan limit today (IST)
	 */
	public record LatestProblems(List<FailingDomain> failingDomains, long deviceLimitHitsToday, long planLimitHitsToday) {
	}

	public record FailingDomain(String domain, long failures, long users) {
	}

	@Schema(description = "Available after billing: every field is null.")
	public record Money(@Schema(nullable = true) Long mrr, @Schema(nullable = true) Long churnedMrr,
			@Schema(nullable = true) Long failedRenewals, @Schema(nullable = true) Long overdueInvoices,
			@Schema(nullable = true) List<Object> latestPayments) {
	}

}
