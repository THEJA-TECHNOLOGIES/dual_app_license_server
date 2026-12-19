package app.dual.dual_license_server.admin;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Writes yesterday's {@code daily_stats} at 02:00 IST and at startup when it is missing (no
 * backfill: older days can't be rebuilt). Scheduling is enabled only here, and only with
 * {@code app.analytics.nightly-enabled} (default true; false in tests).
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnBooleanProperty(name = "app.analytics.nightly-enabled", matchIfMissing = true)
@RequiredArgsConstructor
public class NightlyStatsJob {

	private final DailyStatsService stats;

	@Scheduled(cron = "0 0 2 * * *", zone = "Asia/Kolkata")
	void nightly() {
		this.stats.fillYesterday().subscribe();
	}

	@EventListener(ApplicationReadyEvent.class)
	void onStartup() {
		this.stats.fillYesterday().subscribe();
	}

}
