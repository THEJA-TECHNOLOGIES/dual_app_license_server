package app.dual.dual_license_server.user.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = "Me", description = "The signed-in user's profile.")
public record MeResponse(@Schema(example = "01936f39-0c1d-7a2b-8c3d-4e5f60718293") String id,
		@Schema(description = "Absent for an Apple user who hid their email.", example = "asha@example.com", nullable = true) String email,
		@Schema(description = "`free`, `plus` or `pro`.", example = "free") String planCode) {
}
