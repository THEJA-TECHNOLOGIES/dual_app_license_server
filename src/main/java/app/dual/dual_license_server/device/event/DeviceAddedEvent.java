package app.dual.dual_license_server.device.event;

import app.dual.dual_license_server.device.Device.Platform;

/** A new install was registered for a user (not raised when an install signs in again). */
public record DeviceAddedEvent(String userId, String deviceId, Platform platform, String model) {
}
