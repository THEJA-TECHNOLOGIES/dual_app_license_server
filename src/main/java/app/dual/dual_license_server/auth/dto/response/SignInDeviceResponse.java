package app.dual.dual_license_server.auth.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = "SignInDevice")
public record SignInDeviceResponse(@Schema(example = "01936f3a-7b2c-7d4e-9f10-2a3b4c5d6e7f") String id) {
}
