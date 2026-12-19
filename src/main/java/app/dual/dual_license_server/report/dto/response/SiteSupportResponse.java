package app.dual.dual_license_server.report.dto.response;

import java.time.Instant;
import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

import app.dual.dual_license_server.linkedaccount.LinkedAccount;
import app.dual.dual_license_server.report.SiteSupport;

@Schema(description = "Support for a linked account type or a domain (exactly one is set).")
public record SiteSupportResponse(String id, @Schema(nullable = true) LinkedAccount.Type type,
		@Schema(nullable = true, example = "web.whatsapp.com") String domain, SiteSupport.Status status, SiteSupport.LoginSync loginSync,
		@Schema(description = "Page texts that mean the site refused Dual App.") List<String> unsupportedTextPatterns,
		@Schema(nullable = true) String note, Instant updatedAt) {
}
