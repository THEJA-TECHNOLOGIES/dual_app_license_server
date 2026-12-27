package app.dual.dual_license_server.admin.mapper;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import java.util.List;

import app.dual.dual_license_server.admin.DailyStats;
import app.dual.dual_license_server.admin.Note;
import app.dual.dual_license_server.admin.Staff;
import app.dual.dual_license_server.admin.StaffSession;
import app.dual.dual_license_server.admin.dto.request.AdminOnboardBusinessRequest;
import app.dual.dual_license_server.admin.dto.request.AdminUpdateBusinessRequest;
import app.dual.dual_license_server.admin.dto.response.AnalyticsSnapshotResponse;
import app.dual.dual_license_server.admin.dto.response.AdminBusinessDetailResponse;
import app.dual.dual_license_server.admin.dto.response.AdminBusinessResponse;
import app.dual.dual_license_server.admin.dto.response.AdminActivityDayResponse;
import app.dual.dual_license_server.admin.dto.response.AdminAuditEventResponse;
import app.dual.dual_license_server.admin.dto.response.AdminDeviceResponse;
import app.dual.dual_license_server.admin.dto.response.AdminLicenseResponse;
import app.dual.dual_license_server.admin.dto.response.AdminLinkedAccountResponse;
import app.dual.dual_license_server.admin.dto.response.AdminUserResponse;
import app.dual.dual_license_server.admin.dto.response.AdminSessionResponse;
import app.dual.dual_license_server.admin.dto.response.SearchResponse;
import app.dual.dual_license_server.admin.dto.response.SignedInStaffResponse;
import app.dual.dual_license_server.admin.dto.response.StaffResponse;
import app.dual.dual_license_server.admin.dto.response.StaffSecurityResponse;
import app.dual.dual_license_server.admin.dto.response.AdminWorkspaceResponse;
import app.dual.dual_license_server.admin.dto.response.NoteResponse;
import app.dual.dual_license_server.admin.dto.response.SiteHealthDomainResponse;
import app.dual.dual_license_server.report.SiteFailure;
import app.dual.dual_license_server.common.security.AccessToken;
import app.dual.dual_license_server.business.AuditEvent;
import app.dual.dual_license_server.business.Business;
import app.dual.dual_license_server.business.Workspace;
import app.dual.dual_license_server.business.dto.request.OnboardBusinessRequest;
import app.dual.dual_license_server.business.dto.request.UpdateBusinessRequest;
import app.dual.dual_license_server.business.dto.response.PolicyResponse;
import app.dual.dual_license_server.business.dto.response.SeatsResponse;
import app.dual.dual_license_server.device.Device;
import app.dual.dual_license_server.license.License;
import app.dual.dual_license_server.linkedaccount.LinkedAccount;
import app.dual.dual_license_server.user.User;
import app.dual.dual_license_server.user.UserActivityDay;

@Mapper
public interface AdminMapper {

	SignedInStaffResponse toSignedIn(Staff staff);

	@Mapping(target = "accessToken", source = "token.value")
	@Mapping(target = "accessTokenExpiresAt", source = "token.expiresAt")
	AdminSessionResponse toSession(AccessToken token, Staff staff);

	AnalyticsSnapshotResponse toSnapshot(DailyStats stats);

	@Mapping(target = "totpEnabled", expression = "java(app.dual.dual_license_server.admin.StaffAccess.hasAuthenticator(staff))")
	StaffResponse toStaff(Staff staff);

	@Mapping(target = "startedAt", source = "session.createdAt")
	@Mapping(target = "lastRefreshAt", source = "session.lastUsedAt")
	StaffSecurityResponse.Session toSecuritySession(StaffSession session, boolean current);

	/** Events written before {@code actorType} and {@code scope} existed are a user's, in a Business. */
	@Mapping(target = "actorType", defaultValue = "USER")
	@Mapping(target = "scope", defaultValue = "BUSINESS")
	AdminAuditEventResponse toAuditEvent(AuditEvent event);


	@Mapping(target = "id", source = "user.id")
	@Mapping(target = "businessId", source = "user.businessId")
	AdminUserResponse toUser(User user, String businessName, long activeDevices, long linkedAccounts);

	AdminDeviceResponse toDevice(Device device);

	@Mapping(target = "id", source = "account.id")
	@Mapping(target = "createdAt", source = "account.createdAt")
	@Mapping(target = "workspaceId", source = "account.workspaceId")
	@Mapping(target = "deleted", expression = "java(account.deletedAt() != null)")
	AdminLinkedAccountResponse toLinkedAccount(LinkedAccount account, String identifierMasked, String workspaceName,
			String businessName);

	@Mapping(target = "jti", source = "id")
	AdminLicenseResponse toLicense(License license);

	AdminActivityDayResponse toActivityDay(UserActivityDay day);

	@Mapping(target = "id", source = "user.id")
	@Mapping(target = "businessId", source = "user.businessId")
	SearchResponse.UserHit toUserHit(User user, String businessName);

	SearchResponse.BusinessHit toBusinessHit(Business business);

	@Mapping(target = "id", source = "device.id")
	@Mapping(target = "userId", source = "device.userId")
	SearchResponse.DeviceHit toDeviceHit(Device device, String userEmail);

	OnboardBusinessRequest toOnboard(AdminOnboardBusinessRequest request);

	UpdateBusinessRequest toUpdate(AdminUpdateBusinessRequest request);

	@Mapping(target = "id", source = "business.id")
	@Mapping(target = "seats", source = "seats")
	AdminBusinessResponse toBusiness(Business business, String ownerEmail, boolean ownerJoined, SeatsResponse seats, long workspaces,
			long linkedAccounts);

	@Mapping(target = "id", source = "business.id")
	@Mapping(target = "seats", source = "seats")
	@Mapping(target = "name", source = "business.name")
	@Mapping(target = "status", source = "business.status")
	@Mapping(target = "policy", source = "policy")
	@Mapping(target = "planCode", source = "business.planCode")
	@Mapping(target = "createdAt", source = "business.createdAt")
	@Mapping(target = "updatedAt", source = "business.updatedAt")
	@Mapping(target = "countryCode", expression = "java(app.dual.dual_license_server.business.BusinessService.countryCode(business))")
	AdminBusinessDetailResponse toBusinessDetail(Business business, String contactPhoneMasked, AdminBusinessDetailResponse.Owner owner,
			SeatsResponse seats, AdminBusinessDetailResponse.Limits limits, PolicyResponse policy,
			AdminBusinessDetailResponse.Counts counts,
			app.dual.dual_license_server.admin.dto.response.AdminComplimentarySubscriptionResponse complimentarySubscription);

	default app.dual.dual_license_server.admin.dto.response.AdminComplimentarySubscriptionResponse toComplimentary(
			app.dual.dual_license_server.billing.Subscription sub) {
		if (sub == null) {
			return null;
		}
		app.dual.dual_license_server.billing.SubscriptionService.ComplimentaryMode mode = sub.lifetime()
				? app.dual.dual_license_server.billing.SubscriptionService.ComplimentaryMode.LIFETIME
				: (sub.cancelAtPeriodEnd()
						? app.dual.dual_license_server.billing.SubscriptionService.ComplimentaryMode.FIXED
						: app.dual.dual_license_server.billing.SubscriptionService.ComplimentaryMode.RECURRING);
		return new app.dual.dual_license_server.admin.dto.response.AdminComplimentarySubscriptionResponse(
				sub.planCode(), mode, sub.period(), sub.seats(), sub.currentPeriodEnd(), sub.createdAt(), sub.updatedAt());
	}

	@Mapping(target = "id", source = "workspace.id")
	@Mapping(target = "createdAt", source = "workspace.createdAt")
	AdminWorkspaceResponse toWorkspace(Workspace workspace, long linkedAccountCount, List<AdminLinkedAccountResponse> linkedAccounts);

	NoteResponse toNote(Note note);

	SiteHealthDomainResponse.Report toSiteFailureReport(SiteFailure failure);

}
