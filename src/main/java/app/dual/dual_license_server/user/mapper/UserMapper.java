package app.dual.dual_license_server.user.mapper;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import app.dual.dual_license_server.business.dto.response.BusinessSummaryResponse;
import app.dual.dual_license_server.common.PlanProperties.Plan;
import app.dual.dual_license_server.license.mapper.LicenseMapper;
import app.dual.dual_license_server.user.User;
import app.dual.dual_license_server.user.dto.response.MeResponse;

@Mapper(uses = LicenseMapper.class)
public interface UserMapper {

	@Mapping(target = "id", source = "user.id")
	@Mapping(target = "console2fa", expression = "java(business == null ? null : Boolean.TRUE.equals(user.consoleTotpEnabled()))")
	@Mapping(target = "appLock", expression = "java(Boolean.TRUE.equals(limits.appLock()))")
	MeResponse toMe(User user, Plan limits, BusinessSummaryResponse business);

}
