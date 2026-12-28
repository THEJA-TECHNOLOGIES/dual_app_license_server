package app.dual.dual_license_server.business.mapper;

import java.util.List;

import org.mapstruct.BeanMapping;
import org.mapstruct.Context;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.Named;

import app.dual.dual_license_server.business.AuditEvent;
import app.dual.dual_license_server.business.Business;
import app.dual.dual_license_server.business.BusinessInvite;
import app.dual.dual_license_server.business.BusinessMember;
import app.dual.dual_license_server.business.BusinessRole;
import app.dual.dual_license_server.business.BusinessService;
import app.dual.dual_license_server.business.Workspace;
import app.dual.dual_license_server.business.WorkspaceRole;
import app.dual.dual_license_server.business.dto.response.AuditEventResponse;
import app.dual.dual_license_server.business.dto.response.BusinessLimitsResponse;
import app.dual.dual_license_server.business.dto.response.BusinessResponse;
import app.dual.dual_license_server.business.dto.response.BusinessSummaryResponse;
import app.dual.dual_license_server.business.dto.response.InviteWorkspaceRoleResponse;
import app.dual.dual_license_server.business.dto.response.MemberResponse;
import app.dual.dual_license_server.business.dto.response.MemberDetailResponse;
import app.dual.dual_license_server.business.dto.response.MemberDeviceResponse;
import app.dual.dual_license_server.business.dto.response.MemberWorkspaceRoleResponse;
import app.dual.dual_license_server.business.dto.response.PolicyResponse;
import app.dual.dual_license_server.business.dto.response.PendingInviteResponse;
import app.dual.dual_license_server.business.dto.response.SeatsResponse;
import app.dual.dual_license_server.business.dto.response.UsageResponse;
import app.dual.dual_license_server.business.dto.response.WorkspaceManagerResponse;
import app.dual.dual_license_server.business.dto.response.WorkspaceMemberResponse;
import app.dual.dual_license_server.business.dto.response.WorkspaceResponse;
import app.dual.dual_license_server.common.PlanProperties.Plan;
import app.dual.dual_license_server.common.security.DataCipher;
import app.dual.dual_license_server.device.Device;
import app.dual.dual_license_server.user.User;

@Mapper
public interface BusinessMapper {

	@Mapping(target = "id", source = "business.id")
	@Mapping(target = "name", source = "business.name")
	@Mapping(target = "role", source = "member.businessRole")
	@Mapping(target = "status", source = "business.status")
	@Mapping(target = "policy", expression = "java(policyOf(business, planAllowsAppLock))")
	BusinessSummaryResponse toSummary(Business business, BusinessMember member, boolean planAllowsAppLock);

	PolicyResponse toPolicy(Business.Policy policy, boolean planAllowsAppLock);

	/** The policy that applies now ({@link Business#effectivePolicy}). */
	default PolicyResponse policyOf(Business business, boolean planAllowsAppLock) {
		return toPolicy(business.effectivePolicy(planAllowsAppLock), planAllowsAppLock);
	}

	@Mapping(target = "devices", source = "maxDevices")
	@Mapping(target = "workspaces", source = "maxWorkspaces")
	@Mapping(target = "linkedAccountsPerWorkspace", source = "maxLinkedAccountsPerWorkspace")
	BusinessLimitsResponse toLimits(Plan plan);

	@Mapping(target = "countryCode", source = "business", qualifiedByName = "countryCode")
	@Mapping(target = "seats", source = "seats")
	@Mapping(target = "status", source = "business.status")
	BusinessResponse toResponse(Business business, BusinessLimitsResponse limits, SeatsResponse seats, BusinessRole myRole);

	@Mapping(target = "userId", source = "member.userId")
	@Mapping(target = "name", source = "user.displayName")
	@Mapping(target = "email", source = "user.email")
	@Mapping(target = "status", source = "member.status")
	MemberResponse toMember(BusinessMember member, User user, Long deviceCount, String lastActiveDay,
			List<MemberWorkspaceRoleResponse> workspaceRoles);

	@BeanMapping(ignoreByDefault = true)
	@Mapping(target = "userId", source = "member.userId")
	@Mapping(target = "name", source = "user.displayName")
	@Mapping(target = "businessRole", source = "member.businessRole")
	MemberResponse toBillingView(BusinessMember member, User user);

	@Mapping(target = "userId", source = "member.userId")
	@Mapping(target = "name", source = "user.displayName")
	@Mapping(target = "email", source = "user.email")
	@Mapping(target = "status", source = "member.status")
	@Mapping(target = "joinedAt", source = "member.joinedAt")
	MemberDetailResponse toMemberDetail(BusinessMember member, User user, String lastActiveDay,
			List<MemberWorkspaceRoleResponse> workspaceRoles, List<MemberDeviceResponse> devices, int deviceLimit);

	List<MemberDeviceResponse> toMemberDevices(List<Device> devices);

	@Mapping(target = "id", source = "event.id")
	@Mapping(target = "workspaceId", source = "event.workspaceId")
	AuditEventResponse toAuditEvent(AuditEvent event, String workspaceName);

	@Mapping(target = "email", source = "invite.emailEnc", qualifiedByName = "decrypt")
	@Mapping(target = "sentAt", source = "invite.createdAt")
	@Mapping(target = "workspaceRoles", source = "workspaceRoles")
	PendingInviteResponse toPendingInvite(BusinessInvite invite, List<InviteWorkspaceRoleResponse> workspaceRoles,
			@Context DataCipher cipher);

	@Mapping(target = "workspaceId", source = "workspace.id")
	@Mapping(target = "workspaceName", source = "workspace.name")
	@Mapping(target = "role", source = "role")
	InviteWorkspaceRoleResponse toInviteWorkspaceRole(Workspace workspace, WorkspaceRole role);

	@Mapping(target = "id", source = "workspace.id")
	WorkspaceResponse toWorkspace(Workspace workspace, UsageResponse linkedAccounts, long memberCount,
			List<WorkspaceManagerResponse> managers, boolean locked);

	@Mapping(target = "userId", source = "id")
	@Mapping(target = "name", source = "displayName")
	WorkspaceManagerResponse toManager(User user);

	@Mapping(target = "userId", source = "user.id")
	@Mapping(target = "name", source = "user.displayName")
	@Mapping(target = "email", source = "user.email")
	@Mapping(target = "businessRole", source = "member.businessRole")
	WorkspaceMemberResponse toWorkspaceMember(User user, BusinessMember member, WorkspaceRole role, boolean throughBusinessRole);

	@Mapping(target = "workspaceId", source = "workspace.id")
	@Mapping(target = "name", source = "workspace.name")
	@Mapping(target = "role", source = "role")
	MemberWorkspaceRoleResponse toMemberWorkspaceRole(Workspace workspace, WorkspaceRole role);

	@Named("countryCode")
	default String countryCode(Business business) {
		return BusinessService.countryCode(business);
	}

	@Named("decrypt")
	default String decrypt(String value, @Context DataCipher cipher) {
		return cipher.decrypt(value);
	}

}
