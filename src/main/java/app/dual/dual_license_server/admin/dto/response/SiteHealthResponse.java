package app.dual.dual_license_server.admin.dto.response;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import io.swagger.v3.oas.annotations.media.Schema;

import app.dual.dual_license_server.report.SiteSupport;

@Schema(description = "Site failures per domain in a window, most reported first.")
public record SiteHealthResponse(Instant from, Instant to, List<Domain> domains) {

	@Schema(name = "SiteHealthDomain", description = "One domain's failures: how many, from how many users, by kind, platform and app version.")
	public record Domain(String domain, long count, long users, Map<String, Long> byKind, Map<String, Long> byPlatform,
			@Schema(description = "The five most reported app versions.") List<VersionCount> topAppVersions, Instant lastSeen,
			@Schema(nullable = true, description = "The domain's site support status, if any.") SiteSupport.Status supportStatus) {
	}

	@Schema(name = "SiteHealthVersionCount")
	public record VersionCount(String appVersion, long count) {
	}

}
