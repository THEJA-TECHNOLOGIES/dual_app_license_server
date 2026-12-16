package app.dual.dual_license_server.device;

import java.net.URI;
import java.time.Instant;
import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

import app.dual.dual_license_server.device.Device.Platform;

/**
 * 409 problem detail ({@code /problems/device-limit}) listing the user's active devices, so
 * the app can offer to remove one and try again.
 */
public class DeviceLimitException extends ErrorResponseException {

	public static final URI TYPE = URI.create("/problems/device-limit");

	/** What the app needs to show a device in the "remove one" list. */
	public record DeviceSummary(String id, Platform platform, String model, Instant lastSeenAt) {

		static DeviceSummary of(Device device) {
			return new DeviceSummary(device.id(), device.platform(), device.model(), device.lastSeenAt());
		}

	}

	private final List<DeviceSummary> devices;

	public DeviceLimitException(int maxDevices, List<Device> activeDevices) {
		super(HttpStatus.CONFLICT, problem(maxDevices), null);
		this.devices = activeDevices.stream().map(DeviceSummary::of).toList();
		getBody().setProperty("maxDevices", maxDevices);
		getBody().setProperty("devices", this.devices);
	}

	public List<DeviceSummary> devices() {
		return this.devices;
	}

	/** Adds the one-time value the app sends to {@code POST /v1/auth/complete} after removing a device. */
	public DeviceLimitException withPendingSignIn(String pendingSignIn) {
		getBody().setProperty("pendingSignIn", pendingSignIn);
		return this;
	}

	private static ProblemDetail problem(int maxDevices) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
				"Your plan allows " + maxDevices + " device(s). Remove one to sign in here.");
		problem.setType(TYPE);
		problem.setTitle("Device limit reached");
		return problem;
	}

}
