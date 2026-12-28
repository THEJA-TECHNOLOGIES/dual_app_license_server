package app.dual.dual_license_server.admin;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/** {@code app.admin.allowed-domain}: one domain or several separated by commas. */
class AdminPropertiesTests {

	static AdminProperties with(String allowedDomain) {
		return new Binder(new MapConfigurationPropertySource(Map.of("app.admin.allowed-domain", allowedDomain)))
			.bind("app.admin", AdminProperties.class).get();
	}

	@Test
	void oneDomain() {
		AdminProperties one = with("theja.in");
		assertThat(one.allows("a@theja.in")).isTrue();
		assertThat(one.allows("a@theja.com")).isFalse();
		assertThat(one.allows("a@nottheja.in")).isFalse();
		assertThat(one.domainHint()).isEqualTo("Use an email from theja.in");
	}

	@Test
	void severalDomains() {
		AdminProperties two = with("theja.in, Theja.com");
		assertThat(two.allows("a@theja.in")).isTrue();
		assertThat(two.allows("a@theja.com")).isTrue();
		assertThat(two.allows("a@gmail.com")).isFalse();
		assertThat(two.domainHint()).isEqualTo("Use an email from theja.in or theja.com");
		assertThat(with("a.in,b.in,c.in").domainHint()).isEqualTo("Use an email from a.in, b.in or c.in");
	}

	@Test
	void noDomainAllowsNobody() {
		assertThat(with("").allows("a@theja.in")).isFalse();
		assertThat(with("").domainHint()).isEqualTo("No staff email domain is set up");
	}

}
