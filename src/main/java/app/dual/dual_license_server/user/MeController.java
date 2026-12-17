package app.dual.dual_license_server.user;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.common.OpenApiConfig;
import app.dual.dual_license_server.common.ProblemDoc;
import app.dual.dual_license_server.common.security.CurrentPrincipal;
import app.dual.dual_license_server.user.dto.request.UpdateMeRequest;
import app.dual.dual_license_server.user.dto.response.MeResponse;

/** The signed-in user's profile. Entitlements are added with licenses in phase 3. */
@RestController
@RequiredArgsConstructor
@Tag(name = "Me", description = "The signed-in user.")
@SecurityRequirement(name = OpenApiConfig.BEARER)
public class MeController {

	private final UserService users;

	@Operation(summary = "Get the signed-in user", description = "Returns the user's id, email and plan code.")
	@ApiResponse(responseCode = "200", description = "The user.")
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token, removed device or disabled account (`about:blank`).",
			content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@GetMapping("/v1/me")
	Mono<MeResponse> me(@AuthenticationPrincipal CurrentPrincipal principal) {
		return this.users.me(principal.userId());
	}

	@Operation(summary = "Change the signed-in user's name", description = "Saves `displayName` (trimmed, 1 to 80 characters) and returns the updated profile.")
	@ApiResponse(responseCode = "200", description = "The updated user.")
	@ApiResponse(responseCode = "400", description = "Invalid name (`about:blank`, with an `errors` entry for `displayName`); nothing changed.",
			content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token, removed device or disabled account (`about:blank`).",
			content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@PatchMapping("/v1/me")
	Mono<MeResponse> updateMe(@AuthenticationPrincipal CurrentPrincipal principal, @RequestBody UpdateMeRequest body) {
		return this.users.updateDisplayName(principal.userId(), body.displayName());
	}

}
