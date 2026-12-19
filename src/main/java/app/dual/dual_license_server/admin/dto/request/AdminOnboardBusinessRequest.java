package app.dual.dual_license_server.admin.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import app.dual.dual_license_server.business.Business;
import app.dual.dual_license_server.business.dto.request.UpdateBusinessRequest;

@Schema(description = "A new Business: the company, its Owner to invite, the plan and why.")
public record AdminOnboardBusinessRequest(@Schema(example = "Acme Digital") @NotBlank @Size(max = 120) String name,
		@Size(max = 200) String legalName,
		@Pattern(regexp = UpdateBusinessRequest.GSTIN, message = "must be a GSTIN") String gstin,
		@Size(max = 64) String country, @Size(max = 500) String address, @Size(max = 200) String website,
		@Size(max = 100) String industry, @Size(max = 32) String teamSize,
		@Email @Size(max = 254) String billingEmail, @Size(max = 100) String contactName,
		@Schema(description = "Stored encrypted.") @Size(max = 32) String contactPhone,
		@Schema(example = "owner@acme.example") @NotBlank @Email @Size(max = 254) String ownerEmail,
		@NotBlank @Size(max = 80) String ownerName,
		@Schema(description = "Whether the Owner uses Dual App (takes a seat); default true.") Boolean ownerUsesSeat,
		@Schema(example = "business-plus") @NotBlank @Pattern(regexp = "business-(free|plus|pro)", message = "must be a Business plan") String planCode,
		@Min(0) Integer seats, @Valid Business.LimitOverrides limitOverrides,
		@Schema(example = "Signed order form 2026-118") @NotBlank @Size(min = 5, max = 500) String reason) {

	@Override
	public String toString() {
		return "AdminOnboardBusinessRequest[planCode=" + this.planCode + ", seats=" + this.seats + "]";
	}

}
