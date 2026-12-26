package app.dual.dual_license_server.business.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(name = "DeletionRequest", description = "Why the Business should be deleted (5 to 500 characters; sent to Theja support) and the 6-digit code emailed by `POST /v1/business/deletion-request/code`.")
public record DeletionRequestRequest(@Schema(example = "We are closing the company") @NotBlank @Size(min = 5, max = 500) String reason,
		@Schema(example = "482913") @NotBlank @Size(max = 10) String code) {

	@Override
	public String toString() {
		return "DeletionRequestRequest[]";
	}

}
