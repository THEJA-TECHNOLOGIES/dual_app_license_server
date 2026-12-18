package app.dual.dual_license_server.business.dto.request;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import app.dual.dual_license_server.business.BusinessRole;

@Schema(name = "InviteMembers", description = "Emails to invite (1 to 50) and an optional Business role for all of them.")
public record InviteMembersRequest(
		@Schema(example = "[\"ravi@acme.example\"]") @NotNull @Size(min = 1, max = 50) List<@NotBlank @Email @Size(max = 254) String> emails,
		@Schema(description = "ADMIN or BILLING (Owner only); omit for plain members. Never OWNER.", example = "BILLING", nullable = true) BusinessRole businessRole,
		@Schema(description = "Workspace roles given on join (not for Billing); workspaces archived meanwhile are skipped.", nullable = true) @Size(max = 200) List<@Valid @NotNull WorkspaceGrantRequest> workspaceRoles) {

	@Override
	public String toString() {
		return "InviteMembersRequest[count=" + (this.emails == null ? 0 : this.emails.size()) + ", businessRole="
				+ this.businessRole + "]";
	}

}
