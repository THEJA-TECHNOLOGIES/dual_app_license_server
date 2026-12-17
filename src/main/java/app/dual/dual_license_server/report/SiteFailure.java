package app.dual.dual_license_server.report;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import app.dual.dual_license_server.device.Device.Platform;
import app.dual.dual_license_server.linkedaccount.LinkedAccount.Type;

/** A website that failed to load in Dual App, as one device reported it. Kept 180 days. */
@Document("site_failures")
@CompoundIndex(name = "domain_receivedAt", def = "{ 'domain': 1, 'receivedAt': 1 }")
public record SiteFailure(@Id String id, String userId, String deviceId, Type type, String domain, Kind kind,
		String errorCode, Platform platform, String osVersion, String appVersion, String engineVersion,
		Instant occurredAt, @Indexed(name = "receivedAt_ttl", expireAfter = "180d") Instant receivedAt) {

	public enum Kind {
		RENDER_CRASH, LOAD_ERROR, BLANK_PAGE, SCRIPT_ERRORS, UNSUPPORTED_BROWSER, RELOAD_LOOP
	}

}
