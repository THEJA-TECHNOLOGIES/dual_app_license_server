package app.dual.dual_license_server.admin;

/**
 * The staff member behind a valid admin access token. Inject with
 * {@code @AuthenticationPrincipal StaffPrincipal principal}. The role is read from {@code staff}
 * on each call, not from the token.
 */
public record StaffPrincipal(String staffId, String sessionId) {
}
