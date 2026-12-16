package app.dual.dual_license_server.device;

import java.time.Instant;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.common.security.CurrentPrincipal;
import app.dual.dual_license_server.device.Device.Platform;

/** The signed-in user's devices: list them, or remove one to free its slot. */
@RestController
@RequestMapping("/v1/devices")
public class DeviceController {

	/** {@code current} marks the device making the request. */
	public record DeviceView(String id, Platform platform, String model, String appVersion, Instant createdAt,
			Instant lastSeenAt, boolean current) {
	}

	private final DeviceService devices;

	public DeviceController(DeviceService devices) {
		this.devices = devices;
	}

	@GetMapping
	Flux<DeviceView> list(@AuthenticationPrincipal CurrentPrincipal principal) {
		return this.devices.listActive(principal.userId())
			.map(d -> new DeviceView(d.id(), d.platform(), d.model(), d.appVersion(), d.createdAt(), d.lastSeenAt(),
					d.id().equals(principal.deviceId())));
	}

	/** Revokes the device and its refresh tokens; 404 if it is not one of the caller's active devices. */
	@DeleteMapping("/{id}")
	Mono<ResponseEntity<Void>> remove(@AuthenticationPrincipal CurrentPrincipal principal, @PathVariable String id) {
		return this.devices.remove(principal.userId(), id).thenReturn(ResponseEntity.noContent().build());
	}

}
