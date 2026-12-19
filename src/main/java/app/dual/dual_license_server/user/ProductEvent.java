package app.dual.dual_license_server.user;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import app.dual.dual_license_server.device.Device.Platform;
import app.dual.dual_license_server.user.User.Edition;

/**
 * A product moment for later analytics (upgrade screen seen, a plan limit hit), at most one per
 * user, type and India (IST) day ({@code yyyy-MM-dd}, {@link UserActivityDay#ACTIVITY_ZONE}).
 * Expires 400 days after {@code createdAt}.
 *
 * @param source where it happened: the screen for {@code UPGRADE_VIEWED}, the limit for a limit hit
 * @param platform the device's platform when known
 */
@Document("product_events")
@CompoundIndex(name = "userId_type_day_unique", def = "{ 'userId': 1, 'type': 1, 'day': 1 }", unique = true)
@CompoundIndex(name = "type_day", def = "{ 'type': 1, 'day': 1 }")
public record ProductEvent(@Id String id, String userId, Type type, String source, Platform platform, Edition edition, String day,
		@Indexed(name = "createdAt_ttl", expireAfter = "400d") Instant createdAt) {

	public enum Type {
		UPGRADE_VIEWED, DEVICE_LIMIT_HIT, PLAN_LIMIT_HIT
	}

}
