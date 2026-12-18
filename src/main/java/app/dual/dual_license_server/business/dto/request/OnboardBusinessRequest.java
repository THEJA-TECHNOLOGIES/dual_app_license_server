package app.dual.dual_license_server.business.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import app.dual.dual_license_server.business.Business.LimitOverrides;

/** Dev-only onboarding: the company, its Owner to invite, and the plan. */
public record OnboardBusinessRequest(@NotBlank @Size(max = 120) String name, @Size(max = 200) String legalName,
		@Pattern(regexp = UpdateBusinessRequest.GSTIN, message = "must be a GSTIN") String gstin,
		@Size(max = 64) String country, @Size(max = 500) String address, @Size(max = 200) String website,
		@Size(max = 100) String industry, @Size(max = 32) String teamSize,
		@Email @Size(max = 254) String billingEmail, @Size(max = 100) String contactName,
		@Size(max = 32) String contactPhone, @NotBlank @Email @Size(max = 254) String ownerEmail,
		@NotBlank @Size(max = 80) String ownerName, Boolean ownerUsesSeat,
		@Schema(example = "business-free") @NotBlank @Pattern(regexp = "business-(free|plus|pro)", message = "must be a Business plan") String planCode,
		@Min(0) Integer seats, @Valid LimitOverrides limitOverrides) {

	@Override
	public String toString() {
		return "OnboardBusinessRequest[planCode=" + this.planCode + ", seats=" + this.seats + "]";
	}

}
