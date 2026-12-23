package app.dual.dual_license_server.report;

import java.time.Clock;
import java.time.Instant;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.auth.SignInBudget;
import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.common.ratelimit.RateLimiter;
import app.dual.dual_license_server.report.dto.request.SiteFailuresRequest;
import app.dual.dual_license_server.report.mapper.SiteFailureMapper;

/** Keeps reports of sites that fail to load in Dual App, for the later Site health screen. */
@Slf4j
@Service
@RequiredArgsConstructor
public class SiteFailureService {

	private final SiteFailureRepository failures;

	private final SiteFailureMapper mapper;

	private final RateLimiter rateLimiter;

	private final Clock clock;

	/** Saves each report with the caller's user and device; 100 calls per hour per device. */
	public Mono<Void> report(String userId, String deviceId, SiteFailuresRequest body) {
		log.info("Saving site failure report(s): userId={}, deviceId={}, count={}", userId, deviceId,
				body.reports().size());
		SignInBudget budget = SignInBudget.SITE_FAILURE_REPORT;
		Instant now = this.clock.instant();
		return this.rateLimiter.check(budget.keyPrefix + deviceId, budget.perHour, SignInBudget.WINDOW)
			.then(this.failures.insert(body.reports()
				.stream()
				.map(report -> this.mapper.toDocument(report, Ids.newId(), userId, deviceId, now))
				.toList())
				.then());
	}

}
