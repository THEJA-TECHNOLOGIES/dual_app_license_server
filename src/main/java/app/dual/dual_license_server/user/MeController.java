package app.dual.dual_license_server.user;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.common.OpenApiConfig;
import app.dual.dual_license_server.common.ProblemDoc;
import app.dual.dual_license_server.common.security.CurrentPrincipal;

/** The signed-in user's profile. Entitlements are added with licenses in phase 3. */
@RestController
@Tag(name = "Me", description = "The signed-in user.")
@SecurityRequirement(name = OpenApiConfig.BEARER)
public class MeController {

	@Schema(name = "Me", description = "The signed-in user's profile.")
	public record MeResponse(@Schema(example = "01936f39-0c1d-7a2b-8c3d-4e5f60718293") String id,
			@Schema(description = "Absent for an Apple user who hid their email.", example = "asha@example.com", nullable = true) String email,
			@Schema(description = "`free`, `plus` or `pro`.", example = "free") String planCode) {
	}

	private final UserRepository users;

	public MeController(UserRepository users) {
		this.users = users;
	}

	@Operation(summary = "Get the signed-in user", description = "Returns the user's id, email and plan code.")
	@ApiResponse(responseCode = "200", description = "The user.")
	@ApiResponse(responseCode = "401", description = "Missing or invalid access token, removed device or disabled account (`about:blank`).",
			content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@GetMapping("/v1/me")
	Mono<MeResponse> me(@AuthenticationPrincipal CurrentPrincipal principal) {
		// The access-token check already confirmed this user exists and is active.
		return this.users.findById(principal.userId()).map(user -> new MeResponse(user.id(), user.email(), user.planCode()));
	}

}
