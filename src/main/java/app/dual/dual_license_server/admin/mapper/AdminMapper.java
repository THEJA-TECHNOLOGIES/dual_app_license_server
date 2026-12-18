package app.dual.dual_license_server.admin.mapper;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import app.dual.dual_license_server.admin.Staff;
import app.dual.dual_license_server.admin.dto.response.AdminActivityDayResponse;
import app.dual.dual_license_server.admin.dto.response.AdminAuditEventResponse;
import app.dual.dual_license_server.admin.dto.response.AdminDeviceResponse;
import app.dual.dual_license_server.admin.dto.response.AdminLicenseResponse;
import app.dual.dual_license_server.admin.dto.response.AdminLinkedAccountResponse;
import app.dual.dual_license_server.admin.dto.response.AdminUserResponse;
import app.dual.dual_license_server.admin.dto.response.SearchResponse;
import app.dual.dual_license_server.admin.dto.response.SignedInStaffResponse;
import app.dual.dual_license_server.admin.dto.response.StaffResponse;
import app.dual.dual_license_server.business.AuditEvent;
import app.dual.dual_license_server.business.Business;
import app.dual.dual_license_server.device.Device;
import app.dual.dual_license_server.license.License;
import app.dual.dual_license_server.linkedaccount.LinkedAccount;
import app.dual.dual_license_server.user.User;
import app.dual.dual_license_server.user.UserActivityDay;

@Mapper
public interface AdminMapper {

	SignedInStaffResponse toSignedIn(Staff staff);

	StaffResponse toStaff(Staff staff);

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

}
