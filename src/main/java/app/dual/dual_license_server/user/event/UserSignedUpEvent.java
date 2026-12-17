package app.dual.dual_license_server.user.event;

/** A user was created. Published inside the sign-up transaction; listeners run after commit. */
public record UserSignedUpEvent(String userId, String email) {
}
