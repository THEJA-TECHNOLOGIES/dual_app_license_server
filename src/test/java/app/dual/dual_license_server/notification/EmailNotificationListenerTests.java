package app.dual.dual_license_server.notification;

import com.jayway.jsonpath.JsonPath;

import static app.dual.dual_license_server.auth.AuthTestSupport.device;
import static app.dual.dual_license_server.auth.AuthTestSupport.googleToken;
import static app.dual.dual_license_server.auth.AuthTestSupport.randomEmail;
import static app.dual.dual_license_server.auth.AuthTestSupport.randomIp;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.reactive.TransactionalOperator;
import org.springframework.transaction.reactive.TransactionalEventPublisher;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import app.dual.dual_license_server.TestcontainersConfiguration;
import app.dual.dual_license_server.auth.AuthTestSupport;
import app.dual.dual_license_server.auth.IdTokenDecoders;
import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.user.event.UserSignedUpEvent;

/** Emails go out from events, after commit, and never for a rolled-back transaction. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = { "app.trust-proxy=true",
		"app.auth.google.client-ids=test-client.apps.googleusercontent.com", "app.auth.apple.audiences=app.dual.test" })
@AutoConfigureWebTestClient
@Import(TestcontainersConfiguration.class)
class EmailNotificationListenerTests {

	@TestBean
	IdTokenDecoders idTokenDecoders;

	static IdTokenDecoders idTokenDecoders() {
		return AuthTestSupport.decoders();
	}

	@TestBean
	EmailSender emailSender;

	static EmailSender emailSender() {
		return new CapturingEmailSender();
	}

	@Autowired
	WebTestClient client;

	@Autowired
	TransactionalOperator transactional;

	@Autowired
	TransactionalEventPublisher events;

	/** Sending is fire-and-forget, so poll briefly (test code only). */
	static void eventually(BooleanSupplier condition) {
		long deadline = System.nanoTime() + 5_000_000_000L;
		while (!condition.getAsBoolean()) {
			assertThat(System.nanoTime()).as("condition not met within 5s").isLessThan(deadline);
			try {
				Thread.sleep(50);
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				throw new IllegalStateException(ex);
			}
		}
	}

	CapturingEmailSender sent() {
		return (CapturingEmailSender) this.emailSender;
	}

	@Test
	void signInCodeIsEmailed() {
		String email = randomEmail();
		this.client.post().uri("/v1/auth/email/start").header("X-Forwarded-For", randomIp())
			.bodyValue(Map.of("email", email, "intent", "SIGN_UP")).exchange().expectStatus().isAccepted();
		eventually(() -> sent().lastCode(email) != null);
	}

	@Test
	void signUpSendsOneWelcomeAndANewDeviceAlert() {
		String sub = "g-" + Ids.newId();
		String email = randomEmail();
		this.client.post().uri("/v1/auth/oauth/google").header("X-Forwarded-For", randomIp())
			.bodyValue(Map.of("idToken", googleToken(sub, email, true), "device", device("install-a"), "intent", "SIGN_UP"))
			.exchange().expectStatus().isOk();
		eventually(() -> sent().welcomeCount(email) == 1 && sent().deviceAlertCount(email) == 1);

		// Signing in again from the same install is neither a sign-up nor a new device.
		this.client.post().uri("/v1/auth/oauth/google").header("X-Forwarded-For", randomIp())
			.bodyValue(Map.of("idToken", googleToken(sub, email, true), "device", device("install-a"), "intent", "SIGN_IN"))
			.exchange().expectStatus().isOk();
		assertThat(sent().welcomeCount(email)).isEqualTo(1);
		assertThat(sent().deviceAlertCount(email)).isEqualTo(1);
	}

	@Test
	void eventInARolledBackTransactionSendsNothing() {
		String email = randomEmail();
		Mono<Void> rolledBack = this.events.publishEvent(new UserSignedUpEvent(Ids.newId(), email))
			.then(Mono.error(new IllegalStateException("roll back")));
		StepVerifier.create(this.transactional.transactional(rolledBack)).expectError(IllegalStateException.class).verify();

		Mono<Void> committed = this.events.publishEvent(new UserSignedUpEvent(Ids.newId(), email + ".ok"));
		StepVerifier.create(this.transactional.transactional(committed)).verifyComplete();
		eventually(() -> sent().welcomeCount(email + ".ok") == 1);
		assertThat(sent().welcomeCount(email)).isZero();
	}

	String signUp(String email) {
		return JsonPath.read(this.client.post().uri("/v1/auth/oauth/google").header("X-Forwarded-For", randomIp())
			.bodyValue(Map.of("idToken", googleToken("g-" + email, email, true), "device", device("install-" + Ids.newId()), "intent",
					"SIGN_UP"))
			.exchange().expectStatus().isOk().expectBody(String.class).returnResult().getResponseBody(), "$.refreshToken");
	}

	WebTestClient.ResponseSpec refresh(String token) {
		return this.client.post().uri("/v1/auth/refresh").bodyValue(Map.of("refreshToken", token)).exchange();
	}

	@Test
	void refreshTokenReuseSendsSignedOutForSafetyOnce() {
		String email = randomEmail();
		String first = signUp(email);
		refresh(first).expectStatus().isOk();
		refresh(first).expectStatus().isUnauthorized();
		eventually(() -> sent().signedOutCount(email) == 1);
		// The family is already revoked: presenting the token again sends nothing more.
		refresh(first).expectStatus().isUnauthorized();
		assertThat(sent().signedOutCount(email)).isEqualTo(1);
	}

}
