package app.dual.dual_license_server.business.dto.response;

import java.time.Instant;

/** Dev onboarding result; returns the Owner's raw invite token so a developer can join. */
public record OnboardBusinessResponse(String businessId, String inviteToken, Instant expiresAt) {

	@Override
	public String toString() {
		return "OnboardBusinessResponse[businessId=" + this.businessId + "]";
	}

}
