package app.dual.dual_license_server.report;

import static app.dual.dual_license_server.auth.AuthTestSupport.device;
import static app.dual.dual_license_server.auth.AuthTestSupport.googleToken;
import static app.dual.dual_license_server.auth.AuthTestSupport.randomEmail;
import static app.dual.dual_license_server.auth.AuthTestSupport.randomIp;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.context.annotation.Import;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.reactive.server.WebTestClient;

import app.dual.dual_license_server.TestcontainersConfiguration;
import app.dual.dual_license_server.auth.AuthTestSupport;
import app.dual.dual_license_server.auth.IdTokenDecoders;
import app.dual.dual_license_server.common.Ids;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = { "app.trust-proxy=true",
		"app.auth.google.client-ids=test-client.apps.googleusercontent.com", "app.auth.apple.audiences=app.dual.test" })
@AutoConfigureWebTestClient
@Import(TestcontainersConfiguration.class)
class SiteFailureTests {

	@TestBean
	IdTokenDecoders idTokenDecoders;

	static IdTokenDecoders idTokenDecoders() {
		return AuthTestSupport.decoders();
	}

	@Autowired
	WebTestClient client;

	@Autowired
	ReactiveMongoTemplate mongo;

	record Session(String userId, String deviceId, String access) {
	}

	Session signUp() {
		String body = this.client.post().uri("/v1/auth/oauth/google").header("X-Forwarded-For", randomIp())
			.bodyValue(Map.of("idToken", googleToken("g-" + Ids.newId(), randomEmail(), true), "device", device("install-a"),
					"intent", "SIGN_UP"))
			.exchange().expectStatus().isOk().expectBody(String.class).returnResult().getResponseBody();
		return new Session(JsonPath.read(body, "$.user.id"), JsonPath.read(body, "$.device.id"), JsonPath.read(body, "$.accessToken"));
	}

	static Map<String, Object> report(String domain) {
		Map<String, Object> r = new HashMap<>();
		r.put("type", "CUSTOM");
		r.put("domain", domain);
		r.put("kind", "BLANK_PAGE");
		r.put("errorCode", "ERR_CONNECTION_RESET");
		r.put("platform", "ANDROID");
		r.put("osVersion", "15");
		r.put("appVersion", "3.0.0");
		r.put("occurredAt", "2026-12-17T09:58:00Z");
		return r;
	}

	WebTestClient.ResponseSpec send(Session s, List<Map<String, Object>> reports) {
		return this.client.post().uri("/v1/reports/site-failures").headers(h -> h.setBearerAuth(s.access()))
			.bodyValue(Map.of("reports", reports)).exchange();
	}

	List<SiteFailure> saved(Session s) {
		return this.mongo.find(Query.query(Criteria.where("userId").is(s.userId())), SiteFailure.class).collectList().block();
	}

	@Test
	void validBatchIsSavedWithUserAndDevice() {
		Session s = signUp();
		send(s, List.of(report("mail.example.com"), report("web.whatsapp.com"))).expectStatus().isAccepted();
		List<SiteFailure> saved = saved(s);
		assertThat(saved).hasSize(2).allSatisfy(f -> {
			assertThat(f.userId()).isEqualTo(s.userId());
			assertThat(f.deviceId()).isEqualTo(s.deviceId());
			assertThat(f.receivedAt()).isNotNull();
			assertThat(f.kind()).isEqualTo(SiteFailure.Kind.BLANK_PAGE);
		});
		assertThat(saved).extracting(SiteFailure::domain).containsExactlyInAnyOrder("mail.example.com", "web.whatsapp.com");
	}

	@Test
	void domainThatIsNotABareHostIsRefused() {
		Session s = signUp();
		for (String bad : List.of("example.com/login", "example.com?x=1", "https://example.com", "Example.com", "example.com:443")) {
			send(s, List.of(report(bad))).expectStatus().isBadRequest().expectBody()
				.jsonPath("$.errors[0].field").isEqualTo("reports[0].domain");
		}
		assertThat(saved(s)).isEmpty();
	}

	@Test
	void fiftyOneReportsOrNoneAreRefused() {
		Session s = signUp();
		send(s, Collections.nCopies(51, report("mail.example.com"))).expectStatus().isBadRequest();
		send(s, List.of()).expectStatus().isBadRequest();
		send(s, Collections.nCopies(50, report("mail.example.com"))).expectStatus().isAccepted();
		assertThat(saved(s)).hasSize(50);
	}

}
