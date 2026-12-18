package app.dual.dual_license_server.admin.dto.response;

import java.time.Instant;
import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

import app.dual.dual_license_server.business.Business;
import app.dual.dual_license_server.device.Device;
import app.dual.dual_license_server.user.User;

@Schema(description = "Up to 10 of each: users (email prefix or id), Businesses (name prefix or id), devices (id or install id).")
public record SearchResponse(List<UserHit> users, List<BusinessHit> businesses, List<DeviceHit> devices) {

	@Schema(name = "SearchUserHit", description = "A user; Business members show their Business.")
	public record UserHit(String id, @Schema(nullable = true) String email, @Schema(nullable = true) String displayName,
			User.Edition edition, @Schema(nullable = true) String businessId, @Schema(nullable = true) String businessName) {
	}

	@Schema(name = "SearchBusinessHit")
	public record BusinessHit(String id, String name, String planCode, Business.Status status) {
	}

	@Schema(name = "SearchDeviceHit", description = "A device and its user.")
	public record DeviceHit(String id, String installId, Device.Platform platform, @Schema(nullable = true) String model,
			@Schema(nullable = true) Instant revokedAt, String userId, @Schema(nullable = true) String userEmail) {
	}

}
