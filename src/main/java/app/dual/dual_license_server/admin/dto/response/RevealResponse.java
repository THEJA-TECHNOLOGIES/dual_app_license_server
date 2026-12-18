package app.dual.dual_license_server.admin.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "The full identifier (phone number or username). Shown once; the reveal is audited without it.")
public record RevealResponse(@Schema(nullable = true) String identifier) {

	@Override
	public String toString() {
		return "RevealResponse[]";
	}

}
