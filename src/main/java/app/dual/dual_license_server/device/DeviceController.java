package app.dual.dual_license_server.device;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.common.OpenApiConfig;
import app.dual.dual_license_server.common.ProblemDoc;
import app.dual.dual_license_server.common.security.CurrentPrincipal;
import app.dual.dual_license_server.device.dto.response.DeviceResponse;

/** The signed-in user's devices: list them, or remove one to free its slot. */
@RestController
@RequestMapping("/v1/devices")
@RequiredArgsConstructor
@Tag(name = "Devices", description = "The signed-in user's devices. Each plan allows a number of active devices (free 1; plus and pro unlimited).")
@SecurityRequirement(name = OpenApiConfig.BEARER)
public class DeviceController {

	private final DeviceService devices;

	@Operation(summary = "List devices", description = "The user's active devices, oldest first; `current` marks the calling device.")
	@ApiResponse(responseCode = "200", description = "Active devices.")
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token, removed device or disabled account (`about:blank`).",
			content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@GetMapping
	Flux<DeviceResponse> list(@AuthenticationPrincipal CurrentPrincipal principal) {
		return this.devices.list(principal.userId(), principal.deviceId());
	}

	/** Revokes the device and its refresh tokens; 404 if it is not one of the caller's active devices. */
	@Operation(summary = "Remove a device", description = "Revokes the device and its refresh tokens, freeing its slot; its access token stops working immediately. Removing the calling device works like logout.")
	@ApiResponse(responseCode = "204", description = "Removed.", content = @Content)
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token, removed device or disabled account (`about:blank`).",
			content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "404", description = "`/problems/device-not-found`: not an active device of this user.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@DeleteMapping("/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	Mono<Void> remove(@AuthenticationPrincipal CurrentPrincipal principal,
			@Parameter(description = "Device id.", example = "01936f3a-7b2c-7d4e-9f10-2a3b4c5d6e7f") @PathVariable String id) {
		return this.devices.removeFrom(principal.deviceId(), principal.userId(), id);
	}

}
