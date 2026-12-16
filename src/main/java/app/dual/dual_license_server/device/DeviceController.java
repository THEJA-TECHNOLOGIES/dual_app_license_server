package app.dual.dual_license_server.device;

import java.time.Instant;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.common.OpenApiConfig;
import app.dual.dual_license_server.common.ProblemDoc;
import app.dual.dual_license_server.common.security.CurrentPrincipal;
import app.dual.dual_license_server.device.Device.Platform;

/** The signed-in user's devices: list them, or remove one to free its slot. */
@RestController
@RequestMapping("/v1/devices")
@Tag(name = "Devices", description = "The signed-in user's devices. Each plan allows a number of active devices (free 1, plus 2, pro 3).")
@SecurityRequirement(name = OpenApiConfig.BEARER)
public class DeviceController {

	/** {@code current} marks the device making the request. */
	@Schema(name = "Device", description = "An active device of the user.")
	public record DeviceView(@Schema(example = "01936f3a-7b2c-7d4e-9f10-2a3b4c5d6e7f") String id, @Schema(example = "ANDROID") Platform platform,
			@Schema(example = "Pixel 9", nullable = true) String model,
			@Schema(example = "3.0.0", nullable = true) String appVersion,
			@Schema(example = "2026-12-01T08:00:00Z") Instant createdAt,
			@Schema(example = "2026-12-16T09:30:00Z", nullable = true) Instant lastSeenAt,
			@Schema(description = "True for the device making this request.", example = "true") boolean current) {
	}

	private final DeviceService devices;

	public DeviceController(DeviceService devices) {
		this.devices = devices;
	}

	@Operation(summary = "List devices", description = "The user's active devices, oldest first; `current` marks the calling device.")
	@ApiResponse(responseCode = "200", description = "Active devices.")
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token, removed device or disabled account (`about:blank`).",
			content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@GetMapping
	Flux<DeviceView> list(@AuthenticationPrincipal CurrentPrincipal principal) {
		return this.devices.listActive(principal.userId())
			.map(d -> new DeviceView(d.id(), d.platform(), d.model(), d.appVersion(), d.createdAt(), d.lastSeenAt(),
					d.id().equals(principal.deviceId())));
	}

	/** Revokes the device and its refresh tokens; 404 if it is not one of the caller's active devices. */
	@Operation(summary = "Remove a device", description = "Revokes the device and its refresh tokens, freeing its slot; its access token stops working immediately. Removing the calling device works like logout.")
	@ApiResponse(responseCode = "204", description = "Removed.", content = @Content)
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token, removed device or disabled account (`about:blank`).",
			content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/device-not-found`: not an active device of this user.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@DeleteMapping("/{id}")
	Mono<ResponseEntity<Void>> remove(@AuthenticationPrincipal CurrentPrincipal principal,
			@Parameter(description = "Device id.", example = "01936f3a-7b2c-7d4e-9f10-2a3b4c5d6e7f") @PathVariable String id) {
		return this.devices.remove(principal.userId(), id).thenReturn(ResponseEntity.noContent().build());
	}

}
