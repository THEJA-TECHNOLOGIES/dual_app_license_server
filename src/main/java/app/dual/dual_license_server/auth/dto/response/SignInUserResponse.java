package app.dual.dual_license_server.auth.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = "SignInUser")
public record SignInUserResponse(@Schema(example = "01936f39-0c1d-7a2b-8c3d-4e5f60718293") String id,
		@Schema(description = "Absent for an Apple user who hid their email.", example = "asha@example.com", nullable = true) String email,
		@Schema(description = "`free`, `plus` or `pro`.", example = "free") String planCode,
		@Schema(description = "Null only for accounts created before names were required.", example = "Asha Rao", nullable = true) String displayName) {
}
