package app.dual.dual_license_server.business;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.reactive.server.WebTestClient;

import app.dual.dual_license_server.TestcontainersConfiguration;

/** Without {@code app.dev-tools.enabled} (the default) the onboarding endpoint does not exist. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureWebTestClient
@Import(TestcontainersConfiguration.class)
class DevToolsOffTests {

	@Autowired
	WebTestClient client;

	@Test
	void devBusinessesIsNotFound() {
		this.client.post().uri("/dev/businesses").bodyValue(Map.of("name", "Acme")).exchange().expectStatus().isNotFound();
	}

}
