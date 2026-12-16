package app.dual.dual_license_server.user;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.common.security.CurrentPrincipal;

/** The signed-in user's profile. Entitlements are added with licenses in phase 3. */
@RestController
public class MeController {

	public record MeResponse(String id, String email, String planCode) {
	}

	private final UserRepository users;

	public MeController(UserRepository users) {
		this.users = users;
	}

	@GetMapping("/v1/me")
	Mono<MeResponse> me(@AuthenticationPrincipal CurrentPrincipal principal) {
		// The access-token check already confirmed this user exists and is active.
		return this.users.findById(principal.userId()).map(user -> new MeResponse(user.id(), user.email(), user.planCode()));
	}

}
