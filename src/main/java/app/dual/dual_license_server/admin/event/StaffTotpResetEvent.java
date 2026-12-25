package app.dual.dual_license_server.admin.event;

import java.time.Instant;

/** An Owner ({@code resetBy}) removed a staff member's authenticator; the listener emails the member. */
public record StaffTotpResetEvent(String email, String name, String resetBy, Instant resetAt) {
}
