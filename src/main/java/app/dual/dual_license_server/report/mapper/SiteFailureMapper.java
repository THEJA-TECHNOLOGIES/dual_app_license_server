package app.dual.dual_license_server.report.mapper;

import java.time.Instant;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import app.dual.dual_license_server.report.SiteFailure;
import app.dual.dual_license_server.report.dto.request.SiteFailureReportRequest;

@Mapper
public interface SiteFailureMapper {

	@Mapping(target = "id", source = "id")
	@Mapping(target = "userId", source = "userId")
	@Mapping(target = "deviceId", source = "deviceId")
	@Mapping(target = "receivedAt", source = "receivedAt")
	SiteFailure toDocument(SiteFailureReportRequest report, String id, String userId, String deviceId, Instant receivedAt);

}
