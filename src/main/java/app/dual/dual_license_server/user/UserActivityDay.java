package app.dual.dual_license_server.user;

import java.time.Instant;
import java.time.ZoneId;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import app.dual.dual_license_server.device.Device.Platform;

/**
 * That a user was active on an India (IST) day ({@code yyyy-MM-dd}), for later analytics. Inserted on the
 * first sign-in or refresh of the day and never updated; expires 400 days after
 * {@code firstSeenAt}.
 */
@Document("user_activity_days")
@CompoundIndex(name = "userId_day_unique", def = "{ 'userId': 1, 'day': 1 }", unique = true)
public record UserActivityDay(@Id String id, String userId, String day, Platform platform, String appVersion,
		@Indexed(name = "firstSeenAt_ttl", expireAfter = "400d") Instant firstSeenAt) {

	/** The zone whose calendar date is {@code day}: our users and Businesses are in India. */
	public static final ZoneId ACTIVITY_ZONE = ZoneId.of("Asia/Kolkata");

}
