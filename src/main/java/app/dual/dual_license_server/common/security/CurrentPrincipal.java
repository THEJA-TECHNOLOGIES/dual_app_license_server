package app.dual.dual_license_server.common.security;

/**
 * The caller of an authenticated request, from a valid access token whose device is active.
 * Inject with {@code @AuthenticationPrincipal CurrentPrincipal principal}.
 */
public record CurrentPrincipal(String userId, String deviceId, String plan) {
}
