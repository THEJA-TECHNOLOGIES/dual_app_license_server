package app.dual.dual_license_server.report.mapper;

import org.mapstruct.Mapper;

import app.dual.dual_license_server.report.SiteSupport;
import app.dual.dual_license_server.report.dto.response.SiteSupportResponse;

@Mapper
public interface SiteSupportMapper {

	SiteSupportResponse toResponse(SiteSupport support);

}
