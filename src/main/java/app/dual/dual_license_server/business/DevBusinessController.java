package app.dual.dual_license_server.business;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.business.dto.request.OnboardBusinessRequest;
import app.dual.dual_license_server.business.dto.response.OnboardBusinessResponse;

/**
 * Temporary onboarding until Theja Admin exists. Registered only with
 * {@code app.dev-tools.enabled=true}, which {@code RequiredProductionSettings} refuses under
 * {@code prod}; otherwise {@code /dev/**} is 404.
 */
@RestController
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "app.dev-tools", name = "enabled", havingValue = "true")
public class DevBusinessController {

	private final BusinessService business;

	@PostMapping("/dev/businesses")
	@ResponseStatus(HttpStatus.CREATED)
	Mono<OnboardBusinessResponse> onboardBusiness(@Valid @RequestBody OnboardBusinessRequest body) {
		return this.business.onboard(body);
	}

}
