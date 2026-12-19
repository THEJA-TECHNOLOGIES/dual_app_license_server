package app.dual.dual_license_server.admin.dto.request;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import app.dual.dual_license_server.linkedaccount.LinkedAccount;
import app.dual.dual_license_server.report.SiteSupport;

@Schema(description = "Support for exactly one of a linked account type or a domain, and why.")
public record SiteSupportRequest(@Schema(nullable = true) LinkedAccount.Type type,
		@Schema(nullable = true, example = "web.whatsapp.com") @Size(max = 253) @Pattern(regexp = LinkedAccount.HOST_PATTERN, message = "must be a lower-case host name") String domain,
		@NotNull SiteSupport.Status status, @Schema(description = "Default OFF.", nullable = true) SiteSupport.LoginSync loginSync,
		@Schema(description = "At most 20, each at most 200 characters.") @Size(max = 20) List<@NotBlank @Size(max = 200) String> unsupportedTextPatterns,
		@Schema(nullable = true) @Size(max = 1000) String note,
		@Schema(example = "Login works again after their update") @NotBlank @Size(min = 5, max = 500) String reason) {
}
