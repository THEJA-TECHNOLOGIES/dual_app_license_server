package app.dual.dual_license_server.admin.dto.response;

import java.time.Instant;
import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "The signed-in staff member's own security: authenticator and live sessions, newest first.")
public record StaffSecurityResponse(boolean totpEnabled,
		@Schema(description = "Null without an authenticator, or when it was added before this was kept.", nullable = true) Instant enrolledAt,
		List<Session> sessions) {

	public record Session(String id, Instant startedAt, Instant lastRefreshAt,
			@Schema(description = "The session making this request.") boolean current) {
	}

}
