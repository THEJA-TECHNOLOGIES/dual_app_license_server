package app.dual.dual_license_server.billing;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

import app.dual.dual_license_server.auth.AppleTokenService;
import app.dual.dual_license_server.user.AccountDeletionService;

/**
 * Hourly: ends plans of cancelled or completed subscriptions whose paid period is over (in case
 * the webhook was missed), retries immediate cancels that failed when an owner was deleted, and
 * refreshes RevenueCat subscriptions past their period end from RevenueCat, and runs again
 * Razorpay and RevenueCat webhook events whose processing failed in the last 3 days, and fetches
 * invoice links still missing on recent payments, and drops replacement subscriptions nobody approved.
 * Also hourly: revokes Apple tokens of deleted users that Apple did not take at once.
 * Daily at 02:30 IST: cleans up deleted accounts ({@link AccountDeletionService#cleanUp}).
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

	private final AccountDeletionService accountDeletion;

	private final AppleTokenService appleTokens;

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
			.then(this.subscriptions.settleStaleReplacements())
			.subscribe(null, error -> log.warn("Hourly subscription job failed: {}", error.toString()));
		// On its own, so a failing billing step never holds it back.
		this.appleTokens.retryRevocations()
			.subscribe(null, error -> log.warn("Hourly Apple token job failed: {}", error.toString()));
	}

	/** On its own, so a failing billing step never holds it back. */
	@Scheduled(cron = "0 30 2 * * *", zone = "Asia/Kolkata")
	void daily() {
		this.accountDeletion.cleanUp()
			.subscribe(null, error -> log.warn("Cleaning up deleted accounts failed: {}", error.toString()));
	}

}
