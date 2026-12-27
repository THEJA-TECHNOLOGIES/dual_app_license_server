package app.dual.dual_license_server.business.dto.response;

import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;

import app.dual.dual_license_server.business.Business;
import app.dual.dual_license_server.business.BusinessRole;

@Schema(name = "Business", description = "The caller's Business.")
public record BusinessResponse(@Schema(example = "01936f3a-7b2c-7d4e-9f10-2a3b4c5d6e7f") String id,
		@Schema(example = "Acme Digital") String name,
		@Schema(example = "Acme Digital Private Limited", nullable = true) String legalName,
		@Schema(example = "29ABCDE1234F1Z5", nullable = true) String gstin,
		@Schema(example = "India", nullable = true) String country,
		@Schema(description = "ISO 3166-1 alpha-2, used for prices", example = "IN", nullable = true) String countryCode,
		@Schema(example = "12 MG Road, Bengaluru", nullable = true) String address,
		@Schema(example = "https://acme.example", nullable = true) String website,
		@Schema(example = "Marketing agency", nullable = true) String industry,
		@Schema(example = "11-50", nullable = true) String teamSize,
		@Schema(example = "accounts@acme.example", nullable = true) String billingEmail,
		@Schema(example = "Asha Rao", nullable = true) String contactName,
		@Schema(example = "+919876543210", nullable = true) String contactPhone,
		@Schema(description = "Not used yet.", nullable = true) String logoUrl,
		@Schema(example = "business-free") String planCode, BusinessLimitsResponse limits, SeatsResponse seats,
		@Schema(example = "ACTIVE") Business.Status status,
		@Schema(description = "The caller's role; null for a plain member.", example = "OWNER", nullable = true) BusinessRole myRole,
		@Schema(description = "When the Owner asked for the Business to be deleted; null when not asked.", nullable = true) Instant deletionRequestedAt) {
}
