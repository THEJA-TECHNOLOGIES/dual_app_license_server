package app.dual.dual_license_server.admin;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;

/** Live answers are reused per key while the TTL lasts; a zero TTL never reuses. */
class LiveCacheTests {

	@Test
	void reusesPerKeyAndNeverWithZeroTtl() {
		AtomicInteger computed = new AtomicInteger();
		LiveCache<Integer> cache = new LiveCache<>(Duration.ofMinutes(5));
		assertThat(cache.get("a", () -> Mono.fromCallable(computed::incrementAndGet)).block()).isEqualTo(1);
		assertThat(cache.get("a", () -> Mono.fromCallable(computed::incrementAndGet)).block()).isEqualTo(1);
		assertThat(cache.get("b", () -> Mono.fromCallable(computed::incrementAndGet)).block()).isEqualTo(2);

		LiveCache<Integer> off = new LiveCache<>(Duration.ZERO);
		assertThat(off.get("a", () -> Mono.fromCallable(computed::incrementAndGet)).block()).isEqualTo(3);
		assertThat(off.get("a", () -> Mono.fromCallable(computed::incrementAndGet)).block()).isEqualTo(4);
	}

	@Test
	void errorsAreNotKept() {
		AtomicInteger calls = new AtomicInteger();
		LiveCache<Integer> cache = new LiveCache<>(Duration.ofMinutes(5));
		for (int i = 0; i < 2; i++) {
			Mono<Integer> answer = cache.get("a", () -> Mono.fromCallable(() -> {
				calls.incrementAndGet();
				throw new IllegalStateException("boom");
			}));
			assertThat(answer.onErrorReturn(-1).block()).isEqualTo(-1);
		}
		assertThat(calls.get()).isEqualTo(2);
	}

}
