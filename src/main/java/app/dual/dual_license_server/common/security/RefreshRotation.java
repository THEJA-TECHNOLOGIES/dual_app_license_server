package app.dual.dual_license_server.common.security;

/** Result of a successful refresh: who it was for, and the replacement refresh token. */
public record RefreshRotation(String userId, String deviceId, IssuedRefreshToken refreshToken) {
}
