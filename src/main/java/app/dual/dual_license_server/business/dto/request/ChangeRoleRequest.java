package app.dual.dual_license_server.business.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;

import app.dual.dual_license_server.business.BusinessRole;

@Schema(name = "ChangeRole", description = "The member's new Business role; null makes them a plain member. Never OWNER (use transfer).")
public record ChangeRoleRequest(@Schema(example = "ADMIN", nullable = true) BusinessRole businessRole) {
}
