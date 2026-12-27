package app.dual.dual_license_server.business.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

@Schema(name = "BusinessUpdate", description = "Company fields to change; omitted (null) fields stay as they are. Plan, seats, status and Owner can't be changed here.")
public record UpdateBusinessRequest(@Schema(example = "Acme Digital", nullable = true) @Size(min = 1, max = 120) String name,
		@Schema(nullable = true) @Size(max = 200) String legalName,
		@Schema(example = "29ABCDE1234F1Z5", nullable = true) @Pattern(regexp = GSTIN, message = "must be a GSTIN") String gstin,
		@Schema(example = "India", nullable = true) @Size(max = 64) String country,
		@Schema(description = "ISO 3166-1 alpha-2, used for prices; sets country to its English name. Wins over country.", example = "IN", nullable = true) String countryCode,
		@Schema(nullable = true) @Size(max = 500) String address,
		@Schema(nullable = true) @Size(max = 200) String website,
		@Schema(nullable = true) @Size(max = 100) String industry,
		@Schema(example = "11-50", nullable = true) @Size(max = 32) String teamSize,
		@Schema(nullable = true) @Email @Size(max = 254) String billingEmail,
		@Schema(nullable = true) @Size(max = 100) String contactName,
		@Schema(description = "Stored encrypted.", nullable = true) @Size(max = 32) String contactPhone) {

	/** Indian GSTIN: state code, PAN, entity number, Z, check character. */
	public static final String GSTIN = "^[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]$";

	@Override
	public String toString() {
		return "UpdateBusinessRequest[name=" + this.name + "]";
	}

}
