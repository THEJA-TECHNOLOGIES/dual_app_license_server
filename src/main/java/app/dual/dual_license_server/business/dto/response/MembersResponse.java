package app.dual.dual_license_server.business.dto.response;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = "BusinessMembers", description = "Members and pending invites (invites are empty for a Billing caller).")
public record MembersResponse(List<MemberResponse> members, List<PendingInviteResponse> invites) {
}
