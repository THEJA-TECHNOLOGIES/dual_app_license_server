package app.dual.dual_license_server.common.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;

import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.common.exception.ApiException;
import app.dual.dual_license_server.common.exception.ErrorCode;
import app.dual.dual_license_server.TestcontainersConfiguration;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
class RateLimiterTests {

	@Autowired
	ReactiveMongoTemplate mongo;

	@Test
	void limitPlusOneCallFailsWith429AndRetryAfter() {
		// 10:30 inside the 10:00-11:00 window, so 30 minutes remain.
		Clock clock = Clock.fixed(Instant.parse("2030-01-01T10:30:00Z"), ZoneOffset.UTC);
		RateLimiter limiter = new RateLimiter(this.mongo, clock);
		String key = "test:" + Ids.newId();

		StepVerifier.create(Flux.range(0, 5).concatMap(i -> limiter.check(key, 5, Duration.ofHours(1))))
			.verifyComplete();

		StepVerifier.create(limiter.check(key, 5, Duration.ofHours(1)))
			.expectErrorSatisfies(ex -> {
				assertThat(ex).isInstanceOf(ApiException.class);
				ApiException limited = (ApiException) ex;
				assertThat(limited.getCode()).isEqualTo(ErrorCode.RATE_LIMITED);
				assertThat(limited.getCode().getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
				assertThat(limited.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("1800");
			})
			.verify();
	}

	@Test
	void newWindowStartsFresh() {
		String key = "test:" + Ids.newId();
		RateLimiter first = new RateLimiter(this.mongo, Clock.fixed(Instant.parse("2030-01-01T10:59:00Z"), ZoneOffset.UTC));
		RateLimiter next = new RateLimiter(this.mongo, Clock.fixed(Instant.parse("2030-01-01T11:00:01Z"), ZoneOffset.UTC));

		StepVerifier.create(first.check(key, 1, Duration.ofHours(1))).verifyComplete();
		StepVerifier.create(first.check(key, 1, Duration.ofHours(1))).expectErrorMatches(ex -> ApiException.is(ex, ErrorCode.RATE_LIMITED)).verify();
		StepVerifier.create(next.check(key, 1, Duration.ofHours(1))).verifyComplete();
	}

}
