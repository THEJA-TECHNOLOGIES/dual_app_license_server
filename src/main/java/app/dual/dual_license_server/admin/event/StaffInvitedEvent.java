package app.dual.dual_license_server.admin.event;

import app.dual.dual_license_server.admin.StaffRole;

/** A Theja staff member was invited (as {@code role}, by {@code inviterName}); the listener emails where to sign in. */
public record StaffInvitedEvent(String email, String name, String consoleUrl, StaffRole role, String inviterName) {
}
