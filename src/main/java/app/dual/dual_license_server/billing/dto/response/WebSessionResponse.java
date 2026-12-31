package app.dual.dual_license_server.billing.dto.response;

import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "A 30-minute session for the website's Manage subscription page.")
public record WebSessionResponse(@Schema(description = "Send as `Authorization: Bearer`; works only under `/v1/web/subscription`.") String token,
		Instant expiresAt) {

	@Override
	public String toString() {
		return "WebSessionResponse[expiresAt=" + this.expiresAt + "]";
	}

}
