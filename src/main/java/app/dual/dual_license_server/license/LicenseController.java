package app.dual.dual_license_server.license;

import java.time.Duration;
import java.util.Map;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.common.OpenApiConfig;
import app.dual.dual_license_server.common.ProblemDoc;
import app.dual.dual_license_server.common.security.CurrentPrincipal;
import app.dual.dual_license_server.license.dto.response.LicenseResponse;

/** Licenses the apps verify offline, and the public key that verifies them. */
@RestController
@RequiredArgsConstructor
@Tag(name = "Licenses", description = "Signed licenses for offline feature checks, and the public key set that verifies them.")
public class LicenseController {

	private final LicenseService licenses;

	@Operation(summary = "Issue a license for this device", description = "Signs a license for the calling user and device with the user's current plan and edition (from the server, not the access token). "
			+ "The app calls it after sign-in and then once a day when online. Limit: 60 per hour per device.")
	@ApiResponse(responseCode = "200", description = "The license and its main claims.")
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token, removed device or disabled account (`about:blank`).",
			content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "403", description = "`/problems/no-license-for-web`: a Business console (WEB) session; `/problems/device-removed`: the device was removed from the account (erase its accounts); `/problems/no-seat`: an Owner or Admin without a Dual App seat; `/problems/console-only`: a Billing member; `/problems/member-suspended` or `/problems/business-suspended`.",
			content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "429", description = "`/problems/rate-limited` (with `Retry-After`).",
			content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@SecurityRequirement(name = OpenApiConfig.BEARER)
	@PostMapping("/v1/licenses")
	Mono<LicenseResponse> issue(@AuthenticationPrincipal CurrentPrincipal principal) {
		return this.licenses.issue(principal.userId(), principal.deviceId());
	}

	@Operation(summary = "Public signing keys (JWKS)", description = "Public JWK of the key that signs licenses and access tokens, chosen by `kid`. No token needed; cacheable for an hour.")
	@ApiResponse(responseCode = "200", description = "`{\"keys\": [ ... ]}` with public keys only.")
	@GetMapping("/.well-known/jwks.json")
	ResponseEntity<Map<String, Object>> jwks() {
		return ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofHours(1)).cachePublic()).body(this.licenses.jwks());
	}

}
