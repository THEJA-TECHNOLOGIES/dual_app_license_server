package app.dual.dual_license_server.license.mapper;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import app.dual.dual_license_server.common.PlanProperties.Plan;
import app.dual.dual_license_server.license.dto.response.LimitsResponse;

@Mapper
public interface LicenseMapper {

	@Mapping(target = "linkedAccounts", source = "maxLinkedAccounts")
	@Mapping(target = "devices", source = "maxDevices")
	LimitsResponse toLimits(Plan plan);

}
