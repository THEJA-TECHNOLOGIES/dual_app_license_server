package app.dual.dual_license_server.billing;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Hourly: ends plans of cancelled or completed subscriptions whose paid period is over (in case
 * the webhook was missed), retries immediate cancels that failed when an owner was deleted, and
 * refreshes RevenueCat subscriptions past their period end from RevenueCat, and runs again
 * Razorpay and RevenueCat webhook events whose processing failed in the last 3 days, and fetches
 * invoice links still missing on recent payments.
 * Also turns on scheduling for the plan catalog's reload.
 */
@Slf4j
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@RequiredArgsConstructor
public class SubscriptionExpiryJob {

	private final SubscriptionService subscriptions;

	private final WebhookService razorpayWebhooks;

	private final RevenueCatWebhookService revenueCatWebhooks;

	@Scheduled(cron = "0 5 * * * *")
	void hourly() {
		this.subscriptions.endExpiredPlans()
			.then(this.subscriptions.expireComplimentarySubscriptions())
			.then(this.subscriptions.renewRecurringComplimentarySubscriptions())
			.then(this.subscriptions.retryCancels())
			.then(this.subscriptions.refreshExpiredStoreSubscriptions())
			.then(this.razorpayWebhooks.retryFailed())
			.then(this.revenueCatWebhooks.retryFailed())
			.then(this.subscriptions.fetchMissingInvoiceUrls())
			.subscribe(null, error -> log.warn("Hourly subscription job failed: {}", error.toString()));
	}

}
