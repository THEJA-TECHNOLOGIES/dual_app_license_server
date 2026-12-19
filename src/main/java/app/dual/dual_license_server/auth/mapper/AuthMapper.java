package app.dual.dual_license_server.auth.mapper;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import app.dual.dual_license_server.auth.SignInResult;
import app.dual.dual_license_server.auth.dto.response.SignInDeviceResponse;
import app.dual.dual_license_server.auth.dto.response.SignInResponse;
import app.dual.dual_license_server.auth.dto.response.SignInUserResponse;
import app.dual.dual_license_server.device.Device;
import app.dual.dual_license_server.user.User;

@Mapper
public interface AuthMapper {

	@Mapping(target = "accessToken", source = "accessToken.value")
	@Mapping(target = "accessTokenExpiresAt", source = "accessToken.expiresAt")
	@Mapping(target = "refreshToken", source = "refreshToken.value")
	@Mapping(target = "refreshTokenExpiresAt", source = "refreshToken.expiresAt")
	@Mapping(target = "next", ignore = true)
	@Mapping(target = "pendingToken", ignore = true)
	SignInResponse toResponse(SignInResult result);

	SignInUserResponse toSignInUser(User user);

	SignInDeviceResponse toSignInDevice(Device device);

}
