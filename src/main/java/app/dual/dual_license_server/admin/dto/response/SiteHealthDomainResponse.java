package app.dual.dual_license_server.admin.dto.response;

import java.time.Instant;
import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

import app.dual.dual_license_server.device.Device;
import app.dual.dual_license_server.report.SiteFailure;

@Schema(description = "One domain's failures in a window: the totals, a daily trend (IST days) and the latest 20 reports (no user).")
public record SiteHealthDomainResponse(Instant from, Instant to, SiteHealthResponse.Domain summary, List<Day> trend,
		List<Report> latest) {

	@Schema(name = "SiteHealthDay")
	public record Day(@Schema(example = "2026-12-18") String day, long count) {
	}

	@Schema(name = "SiteHealthReport")
	public record Report(Device.Platform platform, String osVersion, String appVersion, String engineVersion, SiteFailure.Kind kind,
			String errorCode, Instant occurredAt, Instant receivedAt) {
	}

}
