package app.dual.dual_license_server.billing;

import java.time.Duration;
import java.util.List;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.billing.dto.response.PublicPlanResponse;

/** The public plan list for the website, the desktop apps and the Business console. */
@RestController
@RequiredArgsConstructor
@Tag(name = "Billing")
public class PlanController {

	private final PriceService prices;

	@Operation(summary = "List plans and prices", description = "No token. Every offered plan with its limits and, per period, the region's newest price, else the US price (`region` says which), else null. A missing or unknown region is US. Cached for 5 minutes. Mobile apps show store prices instead.")
	@ApiResponse(responseCode = "200", description = "The plans.")
	@GetMapping("/v1/plans")
	Mono<ResponseEntity<List<PublicPlanResponse>>> listPlans(
			@Parameter(description = "Two-letter country code, e.g. `IN`.") @RequestParam(required = false) String region) {
		return this.prices.publicPlans(region)
			.map(plans -> ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofMinutes(5)).cachePublic()).body(plans));
	}

}
