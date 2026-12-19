package app.dual.dual_license_server.report;

import java.time.Instant;
import java.util.List;

import lombok.Builder;
import lombok.With;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import app.dual.dual_license_server.linkedaccount.LinkedAccount;

/**
 * How well Dual App supports a linked account type or a website domain (exactly one of them is
 * set), kept by Theja staff and read by the apps.
 */
@With
@Builder
@Document("site_support")
public record SiteSupport(@Id String id, @Indexed(name = "type_unique", unique = true, sparse = true) LinkedAccount.Type type,
		@Indexed(name = "domain_unique", unique = true, sparse = true) String domain, Status status, LoginSync loginSync,
		List<String> unsupportedTextPatterns, String note, String updatedBy, Instant updatedAt) {

	public enum Status {
		SUPPORTED, KNOWN_ISSUES, NOT_SUPPORTED
	}

	public enum LoginSync {
		ON, BETA, OFF
	}

}
