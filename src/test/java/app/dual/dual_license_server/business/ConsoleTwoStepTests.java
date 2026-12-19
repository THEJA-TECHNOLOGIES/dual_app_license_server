package app.dual.dual_license_server.business;

import static app.dual.dual_license_server.auth.AuthTestSupport.randomEmail;
import static app.dual.dual_license_server.auth.AuthTestSupport.randomIp;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Map;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.reactive.server.WebTestClient;

import app.dual.dual_license_server.common.security.Totp;

/** Optional console 2-step sign-in: set up, enable, the TOTP step at console sign-in, disable. */
class ConsoleTwoStepTests extends BusinessTestBase {

	/** The last step used, so each code is new (the server refuses a step it has seen). */
	long lastStep;

	String nextCode(String secret) {
		long current = Totp.step(Instant.now());
		long step = Math.max(this.lastStep + 1, current - 1);
		assertThat(step).as("ran out of fresh TOTP steps").isLessThanOrEqualTo(current + 1);
		this.lastStep = step;
		return Totp.code(secret, step);
	}

	static String wrong(String code) {
		return code.equals("000000") ? "111111" : "000000";
	}

	String consoleVerifyBody(String email) {
		start(email, "SIGN_IN", "CONSOLE").expectStatus().isAccepted();
		return verify(email, "CONSOLE", null, null).expectStatus().isOk().expectBody(String.class).returnResult().getResponseBody();
	}

	WebTestClient.ResponseSpec totp(String pendingToken, String code) {
		return this.client.post().uri("/v1/auth/console/totp").header("X-Forwarded-For", randomIp())
			.bodyValue(Map.of("pendingToken", pendingToken, "code", code)).exchange();
	}

	/** Sets up and enables 2-step on a console session; returns the secret. */
	String enable(Session console) {
		String body = post("/v1/me/console-2fa/setup", console, Map.of()).expectStatus().isOk().expectBody(String.class).returnResult()
			.getResponseBody();
		String secret = JsonPath.read(body, "$.secret");
		assertThat((String) JsonPath.read(body, "$.otpauthUri")).startsWith("otpauth://totp/Dual%20App%20Console:").contains(secret);
		post("/v1/me/console-2fa/enable", console, Map.of("code", nextCode(secret))).expectStatus().isNoContent();
		return secret;
	}

	@Test
	void setupIsConsoleOnlyAndEnablingNeedsAGoodCode() {
		Session owner = ownerOf("business-pro", 10);
		post("/v1/me/console-2fa/setup", owner, Map.of()).expectStatus().isForbidden().expectBody().jsonPath("$.type")
			.isEqualTo("/problems/console-only");

		Session console = consoleSignIn(owner.email());
		get("/v1/me", console).expectStatus().isOk().expectBody().jsonPath("$.console2fa").isEqualTo(false);
		String secret = JsonPath.read(post("/v1/me/console-2fa/setup", console, Map.of()).expectStatus().isOk().expectBody(String.class)
			.returnResult().getResponseBody(), "$.secret");
		post("/v1/me/console-2fa/enable", console, Map.of("code", wrong(Totp.code(secret, Totp.step(Instant.now())))))
			.expectStatus().isUnauthorized().expectBody().jsonPath("$.type").isEqualTo("/problems/invalid-totp");
		post("/v1/me/console-2fa/enable", console, Map.of("code", nextCode(secret))).expectStatus().isNoContent();
		get("/v1/me", console).expectStatus().isOk().expectBody().jsonPath("$.console2fa").isEqualTo(true);
		post("/v1/me/console-2fa/setup", console, Map.of()).expectStatus().isEqualTo(409).expectBody().jsonPath("$.type")
			.isEqualTo("/problems/console-2fa-enabled");

		get("/v1/me", googleSignUp(randomEmail())).expectStatus().isOk().expectBody().jsonPath("$.console2fa").doesNotExist();
	}

	@Test
	void withTwoStepOnConsoleSignInAsksForTheCodeAndAppSignInDoesNot() {
		Session owner = ownerOf("business-pro", 10);
		String secret = enable(consoleSignIn(owner.email()));

		String body = consoleVerifyBody(owner.email());
		assertThat((String) JsonPath.read(body, "$.next")).isEqualTo("TOTP");
		assertThat((Object) JsonPath.read(body, "$.accessToken")).isNull();
		String pending = JsonPath.read(body, "$.pendingToken");

		totp(pending, wrong(Totp.code(secret, Totp.step(Instant.now())))).expectStatus().isUnauthorized().expectBody()
			.jsonPath("$.type").isEqualTo("/problems/invalid-totp");
		String signedIn = totp(pending, nextCode(secret)).expectStatus().isOk().expectBody(String.class).returnResult().getResponseBody();
		assertThat((String) JsonPath.read(signedIn, "$.accessToken")).isNotBlank();
		assertThat(signedIn).doesNotContain("\"next\"").doesNotContain("pendingToken");
		totp(pending, nextCode(secret)).expectStatus().isUnauthorized().expectBody().jsonPath("$.type")
			.isEqualTo("/problems/invalid-pending-sign-in");

		// The app never asks.
		assertThat(googleSignIn(owner.email(), "install-b").access()).isNotBlank();
	}

	@Test
	void fiveWrongCodesEndThePendingSignInAndDisablingTurnsItOff() {
		Session owner = ownerOf("business-pro", 10);
		Session console = consoleSignIn(owner.email());
		String secret = enable(console);

		String pending = JsonPath.read(consoleVerifyBody(owner.email()), "$.pendingToken");
		String bad = wrong(Totp.code(secret, Totp.step(Instant.now())));
		for (int i = 0; i < 5; i++) {
			totp(pending, bad).expectStatus().isUnauthorized().expectBody().jsonPath("$.type").isEqualTo("/problems/invalid-totp");
		}
		totp(pending, nextCode(secret)).expectStatus().isUnauthorized().expectBody().jsonPath("$.type")
			.isEqualTo("/problems/invalid-pending-sign-in");

		post("/v1/me/console-2fa/disable", console, Map.of("code", nextCode(secret))).expectStatus().isNoContent();
		assertThat((String) JsonPath.read(consoleVerifyBody(owner.email()), "$.accessToken")).isNotBlank();
	}

}
