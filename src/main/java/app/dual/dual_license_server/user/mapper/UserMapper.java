package app.dual.dual_license_server.user.mapper;

import org.mapstruct.Mapper;

import app.dual.dual_license_server.common.PlanProperties.Plan;
import app.dual.dual_license_server.license.mapper.LicenseMapper;
import app.dual.dual_license_server.user.User;
import app.dual.dual_license_server.user.dto.response.MeResponse;

@Mapper(uses = LicenseMapper.class)
public interface UserMapper {

	MeResponse toMe(User user, Plan limits);

}
