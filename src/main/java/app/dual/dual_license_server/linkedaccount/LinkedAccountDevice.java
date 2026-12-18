package app.dual.dual_license_server.linkedaccount;

import java.time.Instant;

import lombok.Builder;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * A device with a web login set up for a workspace linked account (reported by Dual App), so
 * admins see how many devices use it. Deleted when the device is revoked or wiped, or the
 * linked account deleted.
 */
@Builder
@Document("linked_account_devices")
@CompoundIndex(name = "linkedAccountId_deviceId_unique", def = "{ 'linkedAccountId': 1, 'deviceId': 1 }", unique = true)
public record LinkedAccountDevice(@Id String id, String linkedAccountId, String workspaceId, String businessId, String userId,
		@Indexed(name = "deviceId") String deviceId, Instant since) {
}
