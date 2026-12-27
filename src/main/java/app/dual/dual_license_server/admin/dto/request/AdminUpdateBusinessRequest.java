package app.dual.dual_license_server.admin.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import app.dual.dual_license_server.business.dto.request.UpdateBusinessRequest;

@Schema(description = "Company fields to change (null fields stay as they are), and why.")
public record AdminUpdateBusinessRequest(@Schema(nullable = true) @Size(min = 1, max = 120) String name,
		@Schema(nullable = true) @Size(max = 200) String legalName,
		@Schema(nullable = true) @Pattern(regexp = UpdateBusinessRequest.GSTIN, message = "must be a GSTIN") String gstin,
		@Schema(nullable = true) @Size(max = 64) String country,
		@Schema(description = "ISO 3166-1 alpha-2, used for prices; sets country to its English name. Wins over country.", example = "IN", nullable = true) String countryCode,
		@Schema(nullable = true) @Size(max = 500) String address,
		@Schema(nullable = true) @Size(max = 200) String website, @Schema(nullable = true) @Size(max = 100) String industry,
		@Schema(nullable = true) @Size(max = 32) String teamSize,
		@Schema(nullable = true) @Email @Size(max = 254) String billingEmail,
		@Schema(nullable = true) @Size(max = 100) String contactName,
		@Schema(description = "Stored encrypted.", nullable = true) @Size(max = 32) String contactPhone,
		@Schema(example = "Customer asked on ticket 5120") @NotBlank @Size(min = 5, max = 500) String reason) {

	@Override
	public String toString() {
		return "AdminUpdateBusinessRequest[name=" + this.name + "]";
	}

}
