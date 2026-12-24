package app.dual.dual_license_server.billing;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.reactivestreams.Publisher;
import reactor.test.StepVerifier;

import app.dual.dual_license_server.common.exception.ApiException;
import app.dual.dual_license_server.common.exception.ErrorCode;

/** A payment provider that accepts the request but never answers. */
class ProviderTimeoutTests {

	static final Duration TIMEOUT = Duration.ofMillis(300);

	@Test
	void aSilentProviderIsTheProviderErrorAfterTheTimeout() {
		FakeRazorpay razorpay = new FakeRazorpay();
		razorpay.staySilent("GET", "/v1/subscriptions");
		timesOut(new RazorpayClient(new RazorpayProperties("key", "secret", "hook", razorpay.baseUrl(), TIMEOUT))
			.fetchSubscription("sub_1"));
		assertThat(razorpay.requests()).hasSize(1);

		FakeRevenueCat revenueCat = new FakeRevenueCat();
		revenueCat.staySilent("GET", "/customers/");
		timesOut(new RevenueCatClient(
				new RevenueCatProperties("key", "project", "hook", false, revenueCat.baseUrl(), TIMEOUT, Map.of()))
			.subscriptions("user"));
		assertThat(revenueCat.requests()).hasSize(1);
	}

	/** Fails with 502 well before the fake closes the connection at five seconds. */
	static void timesOut(Publisher<?> call) {
		StepVerifier.create(call)
			.expectErrorSatisfies(error -> assertThat(ApiException.is(error, ErrorCode.PAYMENT_PROVIDER_ERROR)).isTrue())
			.verify(Duration.ofSeconds(3));
	}

}
