package app.dual.dual_license_server.admin;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * Totals that are only true on the day, recorded once per IST day ({@code yyyy-MM-dd}) because
 * they can't be rebuilt later. Users without an edition count as Personal.
 *
 * @param day the IST day, also the id, so a day is written once
 * @param partial written by hand during the day (replaced by the nightly write)
 * @param personalUsersAtLimit Personal users whose live linked accounts reach their plan's limit
 */
@Document("daily_stats")
public record DailyStats(@Id String day, Instant createdAt, boolean partial, Edition personal, Edition business,
		long personalUsersAtLimit, Businesses businesses) {

	/**
	 * One edition's totals. Paying users: ACTIVE users on a plan other than free and
	 * business-free. Devices: active app devices (not console sessions). Linked accounts: live
	 * Personal ones for PERSONAL, live workspace ones for BUSINESS.
	 */
	public record Edition(long users, Map<String, Long> usersByStatus, Map<String, Long> usersByPlan,
			Map<String, Long> payingUsersByPlan, long devices, Map<String, Long> devicesByPlatform,
			List<Count> devicesByAppVersion, long linkedAccounts, Map<String, Long> linkedAccountsByType) {
	}

	/** Seats bought: the plan's included seats, else the Business's seats; used: members using a seat. */
	public record Businesses(Map<String, Long> byStatus, long seatsBought, long seatsUsed, long workspaces,
			long workspacesAtLimit) {
	}

	/** A value and its count (app versions contain dots, so they can't be map keys). */
	public record Count(String key, long count) {
	}

}
