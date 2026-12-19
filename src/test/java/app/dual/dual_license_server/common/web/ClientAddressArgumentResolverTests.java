package app.dual.dual_license_server.common.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetSocketAddress;

import org.junit.jupiter.api.Test;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;

/** The client address comes from the entry our proxy added, never from what the caller wrote. */
class ClientAddressArgumentResolverTests {

	static MockServerHttpRequest request(String... forwarded) {
		MockServerHttpRequest.BaseBuilder<?> builder = MockServerHttpRequest.get("/")
			.remoteAddress(new InetSocketAddress("10.0.0.9", 40000));
		for (String header : forwarded) {
			builder.header("X-Forwarded-For", header);
		}
		return builder.build();
	}

	@Test
	void oneHopTakesTheLastEntryAndIgnoresASpoofedFirstOne() {
		ClientAddressArgumentResolver resolver = new ClientAddressArgumentResolver(true, 1);
		assertThat(resolver.of(request("1.2.3.4, 203.0.113.7"))).isEqualTo("203.0.113.7");
		assertThat(resolver.of(request("203.0.113.7"))).isEqualTo("203.0.113.7");
		assertThat(resolver.of(request("1.2.3.4", "203.0.113.7"))).isEqualTo("203.0.113.7");
	}

	@Test
	void twoHopsTakeTheSecondFromTheRight() {
		ClientAddressArgumentResolver resolver = new ClientAddressArgumentResolver(true, 2);
		assertThat(resolver.of(request("1.2.3.4, 203.0.113.7, 10.1.1.1"))).isEqualTo("203.0.113.7");
	}

	@Test
	void fewerEntriesThanHopsUseTheSocketAddress() {
		assertThat(new ClientAddressArgumentResolver(true, 2).of(request("203.0.113.7"))).isEqualTo("10.0.0.9");
		assertThat(new ClientAddressArgumentResolver(true, 1).of(request())).isEqualTo("10.0.0.9");
		assertThat(new ClientAddressArgumentResolver(true, 1).of(request(" , "))).isEqualTo("10.0.0.9");
	}

	@Test
	void withoutTrustProxyTheHeaderIsIgnored() {
		assertThat(new ClientAddressArgumentResolver(false, 1).of(request("1.2.3.4, 203.0.113.7"))).isEqualTo("10.0.0.9");
	}

}
