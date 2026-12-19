package app.dual.dual_license_server.common.docs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.reactive.server.WebTestClient;

import app.dual.dual_license_server.TestcontainersConfiguration;

/**
 * The api-docs capability with docs enabled (the default outside prod), and the drift check:
 * {@code docs/openapi.yaml} must equal the document generated from the code.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureWebTestClient
@Import(TestcontainersConfiguration.class)
class OpenApiDocTests {

	static final Path COMMITTED = Path.of("docs", "openapi.yaml");

	@Autowired
	WebTestClient client;

	String json() {
		// Generating the document on the first request can pass the default 5 s under full-suite load.
		return this.client.mutate().responseTimeout(Duration.ofSeconds(30)).build().get().uri("/v3/api-docs").exchange().expectStatus().isOk()
			.expectBody(String.class).returnResult().getResponseBody();
	}

	@Test
	void docsAreServedWithoutATokenWithTitleAndBearerScheme() {
		String doc = json();
		assertThat((String) JsonPath.read(doc, "$.info.title")).isEqualTo("Dual App License Server");
		assertThat((String) JsonPath.read(doc, "$.components.securitySchemes.bearer-jwt.scheme")).isEqualTo("bearer");
		assertThat((String) JsonPath.read(doc, "$.components.securitySchemes.bearer-jwt.bearerFormat")).isEqualTo("JWT");
		this.client.get().uri("/swagger-ui.html").exchange().expectStatus().value(status -> assertThat(status).isNotEqualTo(401));
	}

	@Test
	void protectedEndpointsAndOnlyThoseRequireTheBearerScheme() {
		String doc = json();
		Map<String, String> secured = Map.of("/v1/me", "get", "/v1/devices", "get", "/v1/devices/{id}", "delete",
				"/v1/auth/logout", "post");
		secured.forEach((path, method) -> assertThat(security(doc, path, method)).as(method + " " + path)
			.isEqualTo(List.of(Map.of("bearer-jwt", List.of()))));
		for (String path : List.of("/v1/auth/email/start", "/v1/auth/email/verify", "/v1/auth/oauth/google",
				"/v1/auth/oauth/apple", "/v1/auth/oauth/sign-up", "/v1/auth/complete", "/v1/auth/refresh")) {
			assertThat(security(doc, path, "post")).as(path).isNull();
		}
	}

	@Test
	void everyProblemTypeIsDocumented() {
		String doc = json();
		for (String type : List.of("account-disabled", "account-exists", "account-not-found", "email-required", "email-unavailable", "invalid-sign-up-token", "code-expired", "device-limit", "device-not-found", "invalid-code", "linked-account-not-found", "plan-limit", "personal-only", "not-enough-seats", "invite-not-found", "invite-expired", "business-suspended", "member-suspended", "not-business-admin", "business-role-required", "member-not-found", "owner-change-not-allowed", "invalid-transfer-target", "no-license-for-web", "console-only", "workspace-not-found", "workspace-name-taken", "restore-window-passed", "invalid-workspace-member", "type-not-allowed", "duplicate-identifier", "device-wiped",
				"invalid-id-token", "invalid-pending-sign-in", "invalid-refresh-token", "rate-limited", "token-reused",
				"too-many-attempts", "admin-not-staff", "invalid-totp", "admin-session-expired", "forbidden",
				"step-up-required", "admin-role-required", "last-owner", "self-change-not-allowed",
				"staff-not-found", "user-not-found", "business-not-found", "email-is-personal", "owner-already-joined", "owner-not-joined", "owner-must-transfer", "console-2fa-enabled")) {
			assertThat(doc).as(type).contains("/problems/" + type);
		}
	}

	@Test
	void committedSpecMatchesTheCode() throws IOException {
		// The spec is larger than WebClient's default 256 KB buffer.
		String generated = this.client.mutate().codecs(codecs -> codecs.defaultCodecs().maxInMemorySize(4 * 1024 * 1024)).build()
			.get().uri("/v3/api-docs.yaml").exchange().expectStatus().isOk()
			.expectBody(String.class).returnResult().getResponseBody();
		assertThat(generated).startsWith("openapi:");
		String committed = Files.exists(COMMITTED) ? Files.readString(COMMITTED, StandardCharsets.UTF_8) : null;
		if (!generated.equals(committed)) {
			Files.createDirectories(COMMITTED.getParent());
			Files.writeString(COMMITTED, generated, StandardCharsets.UTF_8);
			fail(COMMITTED + " was out of date and has been regenerated from the code; review and commit it.");
		}
	}

	@SuppressWarnings("unchecked")
	static List<Object> security(String doc, String path, String method) {
		Map<String, Object> operation = JsonPath.read(doc, "$.paths['" + path + "']." + method);
		return (List<Object>) operation.get("security");
	}

}
