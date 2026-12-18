package app.dual.dual_license_server.business.dto.response;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = "InviteResults", description = "What happened to each email.")
public record InviteResultsResponse(List<Result> results) {

	@Schema(name = "InviteResult")
	public record Result(@Schema(example = "ravi@acme.example") String email, @Schema(example = "INVITED") Outcome outcome) {
	}

	/** INVITED and RESENT were emailed; the others were refused for that email only. */
	public enum Outcome {
		INVITED, RESENT, EMAIL_IS_PERSONAL, ALREADY_MEMBER
	}

}
