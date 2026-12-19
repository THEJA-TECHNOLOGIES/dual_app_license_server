package app.dual.dual_license_server.billing;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Hourly: ends plans of cancelled or completed subscriptions whose paid period is over (in case
 * the webhook was missed) and retries immediate cancels that failed when an owner was deleted.
 * Also turns on scheduling for the plan catalog's reload.
 */
@Slf4j
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@RequiredArgsConstructor
public class SubscriptionExpiryJob {

	private final SubscriptionService subscriptions;

	@Scheduled(cron = "0 5 * * * *")
	void hourly() {
		this.subscriptions.endExpiredPlans()
			.then(this.subscriptions.retryCancels())
			.subscribe(null, error -> log.warn("Hourly subscription job failed: {}", error.toString()));
	}

}
