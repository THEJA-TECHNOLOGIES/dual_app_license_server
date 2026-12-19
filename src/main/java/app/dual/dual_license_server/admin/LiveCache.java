package app.dual.dual_license_server.admin;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

import reactor.core.publisher.Mono;

/**
 * Reuses a live analytics answer for {@code app.analytics.cache-ttl} per query key, in this
 * instance's memory. Errors and empty answers are not kept. Cleared when it holds 500 keys.
 */
final class LiveCache<T> {

	static final int MAX_KEYS = 500;

	private final Map<String, Mono<T>> answers = new ConcurrentHashMap<>();

	private final Duration ttl;

	LiveCache(Duration ttl) {
		this.ttl = ttl;
	}

	Mono<T> get(String key, Supplier<Mono<T>> compute) {
		if (this.ttl.isZero() || this.ttl.isNegative()) {
			return compute.get();
		}
		if (this.answers.size() >= MAX_KEYS) {
			this.answers.clear();
		}
		return this.answers.computeIfAbsent(key,
				_ -> compute.get().cache(_ -> this.ttl, _ -> Duration.ZERO, () -> Duration.ZERO));
	}

}
