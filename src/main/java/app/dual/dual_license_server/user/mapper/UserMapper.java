package app.dual.dual_license_server.user.mapper;

import org.mapstruct.Mapper;

import app.dual.dual_license_server.user.User;
import app.dual.dual_license_server.user.dto.response.MeResponse;

@Mapper
public interface UserMapper {

	MeResponse toMe(User user);

}
