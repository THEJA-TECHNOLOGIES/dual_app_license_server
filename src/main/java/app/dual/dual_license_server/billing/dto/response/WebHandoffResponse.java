package app.dual.dual_license_server.billing.dto.response;

import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "A code that signs the user in to the website's Manage subscription page once.")
public record WebHandoffResponse(@Schema(description = "Put it after the `#` of the page's link, never in the query.") String code,
		@Schema(description = "2 minutes from now.") Instant expiresAt) {

	@Override
	public String toString() {
		return "WebHandoffResponse[expiresAt=" + this.expiresAt + "]";
	}

}
