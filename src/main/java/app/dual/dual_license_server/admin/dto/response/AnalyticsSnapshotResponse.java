package app.dual.dual_license_server.admin.dto.response;

import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "The snapshot written.")
public record AnalyticsSnapshotResponse(@Schema(description = "IST day.", example = "2026-12-19") String day,
		@Schema(description = "Always true for a hand-written snapshot; the nightly write replaces it.") boolean partial,
		Instant createdAt) {
}
