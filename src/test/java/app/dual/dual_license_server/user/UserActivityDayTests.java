package app.dual.dual_license_server.user;

import static app.dual.dual_license_server.auth.AuthTestSupport.device;
import static app.dual.dual_license_server.auth.AuthTestSupport.googleToken;
import static app.dual.dual_license_server.auth.AuthTestSupport.randomEmail;
import static app.dual.dual_license_server.auth.AuthTestSupport.randomIp;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;

import java.time.LocalDate;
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
import org.springframework.data.mongodb.core.query.UpdateDefinition;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.TestcontainersConfiguration;
import app.dual.dual_license_server.auth.AuthTestSupport;
import app.dual.dual_license_server.auth.IdTokenDecoders;
import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.device.Device.Platform;

/** One activity row per user per IST day, written on sign-in and refresh without affecting them. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = { "app.trust-proxy=true",
		"app.auth.google.client-ids=test-client.apps.googleusercontent.com", "app.auth.apple.audiences=app.dual.test" })
@AutoConfigureWebTestClient
@Import(TestcontainersConfiguration.class)
class UserActivityDayTests {

	@TestBean
	IdTokenDecoders idTokenDecoders;

	static IdTokenDecoders idTokenDecoders() {
		return AuthTestSupport.decoders();
	}

	@Autowired
	WebTestClient client;

	@MockitoSpyBean
	ReactiveMongoTemplate mongo;

	/** Signs up a new Google user; returns [userId, refreshToken]. */
	String[] signUp() {
		String body = this.client.post().uri("/v1/auth/oauth/google").header("X-Forwarded-For", randomIp())
			.bodyValue(Map.of("idToken", googleToken("g-" + Ids.newId(), randomEmail(), true), "device", device("install-1"),
					"intent", "SIGN_UP"))
			.exchange().expectStatus().isOk().expectBody(String.class).returnResult().getResponseBody();
		return new String[] { JsonPath.read(body, "$.user.id"), JsonPath.read(body, "$.refreshToken") };
	}

	String refresh(String refreshToken) {
		String body = this.client.post().uri("/v1/auth/refresh").bodyValue(Map.of("refreshToken", refreshToken))
			.exchange().expectStatus().isOk().expectBody(String.class).returnResult().getResponseBody();
		return JsonPath.read(body, "$.refreshToken");
	}

	List<UserActivityDay> rows(String userId) {
		return this.mongo.find(Query.query(Criteria.where("userId").is(userId)), UserActivityDay.class).collectList().block();
	}

	/** Writes are fire-and-forget: wait for the first row, then give any others time to land. */
	List<UserActivityDay> settledRows(String userId) throws InterruptedException {
		long deadline = System.nanoTime() + 5_000_000_000L;
		while (rows(userId).isEmpty()) {
			assertThat(System.nanoTime()).as("no activity row within 5s").isLessThan(deadline);
			Thread.sleep(50);
		}
		Thread.sleep(300);
		return rows(userId);
	}

	@Test
	void signInAndTwoRefreshesOnOneDayGiveOneRow() throws InterruptedException {
		String[] user = signUp();
		refresh(refresh(user[1]));

		List<UserActivityDay> rows = settledRows(user[0]);
		assertThat(rows).hasSize(1);
		UserActivityDay row = rows.get(0);
		assertThat(row.day()).isEqualTo(LocalDate.now(UserActivityDay.ACTIVITY_ZONE).toString());
		assertThat(row.platform()).isEqualTo(Platform.ANDROID);
		assertThat(row.appVersion()).isEqualTo("3.0.0");
		assertThat(row.firstSeenAt()).isNotNull();
		assertThat(row.edition()).isEqualTo(User.Edition.PERSONAL);
		assertThat(row.businessId()).isNull();
	}

	@Test
	void failingActivityWriteDoesNotFailTheRefresh() throws InterruptedException {
		String[] user = signUp();
		settledRows(user[0]);
		doReturn(Mono.error(new IllegalStateException("database down"))).when(this.mongo)
			.upsert(any(Query.class), any(UpdateDefinition.class), eq(UserActivityDay.class));

		assertThat(refresh(user[1])).isNotBlank();
	}

}
