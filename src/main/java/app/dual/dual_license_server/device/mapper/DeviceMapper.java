package app.dual.dual_license_server.device.mapper;

import java.util.List;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import app.dual.dual_license_server.device.Device;
import app.dual.dual_license_server.device.dto.response.DeviceResponse;
import app.dual.dual_license_server.device.dto.response.DeviceSummaryResponse;

@Mapper
public interface DeviceMapper {

	@Mapping(target = "current", expression = "java(device.id().equals(currentDeviceId))")
	DeviceResponse toResponse(Device device, String currentDeviceId);

	List<DeviceSummaryResponse> toSummaries(List<Device> devices);

	DeviceSummaryResponse toSummary(Device device);

}
