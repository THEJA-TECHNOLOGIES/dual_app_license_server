package app.dual.dual_license_server.common.docs;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.reactive.server.WebTestClient;

import app.dual.dual_license_server.TestcontainersConfiguration;

/** "No docs in production": with docs off (as under prod) the paths are neither served nor opened. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT,
		properties = { "springdoc.api-docs.enabled=false", "springdoc.swagger-ui.enabled=false" })
@AutoConfigureWebTestClient
@Import(TestcontainersConfiguration.class)
class OpenApiDisabledTests {

	@Autowired
	WebTestClient client;

	@Test
	void docsPathsAre401() {
		for (String path : new String[] { "/v3/api-docs", "/v3/api-docs.yaml", "/swagger-ui.html", "/swagger-ui/index.html" }) {
			this.client.get().uri(path).exchange().expectStatus().isUnauthorized();
		}
	}

}
