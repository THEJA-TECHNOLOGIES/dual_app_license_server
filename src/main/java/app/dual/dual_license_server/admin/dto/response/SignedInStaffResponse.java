package app.dual.dual_license_server.admin.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

import app.dual.dual_license_server.admin.StaffRole;

@Schema(description = "The signed-in staff member.")
public record SignedInStaffResponse(String id, String name, String email, StaffRole role) {
}
