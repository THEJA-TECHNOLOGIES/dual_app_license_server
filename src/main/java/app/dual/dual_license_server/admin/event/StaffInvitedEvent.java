package app.dual.dual_license_server.admin.event;

/** A Theja staff member was invited; the listener emails where to sign in. */
public record StaffInvitedEvent(String email, String name, String consoleUrl) {
}
