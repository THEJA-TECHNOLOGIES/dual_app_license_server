package app.dual.dual_license_server.business;

import static app.dual.dual_license_server.auth.AuthTestSupport.device;
import static app.dual.dual_license_server.auth.AuthTestSupport.googleToken;
import static app.dual.dual_license_server.auth.AuthTestSupport.randomEmail;
import static app.dual.dual_license_server.auth.AuthTestSupport.randomIp;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.reactive.server.WebTestClient;

import app.dual.dual_license_server.device.Device.Platform;
import app.dual.dual_license_server.device.DeviceRepository;

/** {@code client: CONSOLE} email sign-in for Owner, Admin and Billing members. */
class ConsoleSignInTests extends BusinessTestBase {

	@Autowired
	DeviceRepository devices;

	WebTestClient.ResponseSpec start(String email, String intent, String client) {
		Map<String, Object> body = new HashMap<>(Map.of("email", email, "intent", intent));
		if (client != null) {
			body.put("client", client);
		}
		return this.client.post().uri("/v1/auth/email/start").header("X-Forwarded-For", randomIp()).bodyValue(body).exchange();
	}

	Session consoleSignIn(String email) {
		start(email, "SIGN_IN", "CONSOLE").expectStatus().isAccepted();
		Map<String, Object> body = Map.of("email", email, "code", sender().lastCode(email), "device", device("browser-1"),
				"client", "CONSOLE");
		return session(this.client.post().uri("/v1/auth/email/verify").header("X-Forwarded-For", randomIp()).bodyValue(body)
			.exchange().expectStatus().isOk().expectBody(String.class).returnResult().getResponseBody(), email);
	}

	@Test
	void ownerAdminAndBillingGetACode() {
		Session owner = ownerOf("business-pro", 10);
		for (String email : List.of(owner.email(), member(owner, "ADMIN").email(), member(owner, "BILLING").email())) {
			start(email, "SIGN_IN", "CONSOLE").expectStatus().isAccepted();
			assertThat(sender().lastCode(email)).isNotNull();
		}
	}

	@Test
	void everyoneElseGetsTheSame403() {
		Session owner = ownerOf("business-pro", 10);
		String plain = member(owner, null).email();
		String personal = randomEmail();
		googleSignUp(personal);
		for (String email : List.of(plain, personal, randomEmail())) {
			start(email, "SIGN_IN", "CONSOLE").expectStatus().isForbidden().expectBody()
				.jsonPath("$.type").isEqualTo("/problems/not-business-admin")
				.jsonPath("$.detail").isEqualTo("The console is for Business owners, admins and billing members.");
			assertThat(sender().lastCode(email)).isNull();
		}
		start(owner.email(), "SIGN_UP", "CONSOLE").expectStatus().isBadRequest();
	}

	@Test
	void consoleSessionIsAWebDeviceOutsideTheLimitWithoutALicense() throws Exception {
		Session owner = ownerOf("business-free", 0);
		Session console = consoleSignIn(owner.email());
		assertThat(this.devices.findById(console.deviceId()).block().platform()).isEqualTo(Platform.WEB);
		assertThat(console.claims().getStringClaim("brole")).isEqualTo("OWNER");
		get("/v1/business", console).expectStatus().isOk();
		post("/v1/licenses", console, Map.of()).expectStatus().isForbidden()
			.expectBody().jsonPath("$.type").isEqualTo("/problems/no-license-for-web");
		post("/v1/licenses", owner, Map.of()).expectStatus().isOk();
		// business-free allows 1 device and the console session does not take it.
		googleSignIn(owner.email(), "install-a");
		google(owner.email(), "SIGN_IN", "install-b", null).expectStatus().isEqualTo(409)
			.expectBody().jsonPath("$.devices.length()").isEqualTo(1);
	}

	@Test
	void appSignInCannotClaimTheWebPlatform() {
		Map<String, Object> web = new HashMap<>(device("install-w"));
		web.put("platform", "WEB");
		String email = randomEmail();
		this.client.post().uri("/v1/auth/oauth/google").header("X-Forwarded-For", randomIp())
			.bodyValue(Map.of("idToken", googleToken("g-" + email, email, true),
					"device", web, "intent", "SIGN_UP"))
			.exchange().expectStatus().isBadRequest().expectBody().jsonPath("$.errors[0].field").isEqualTo("device.platform");
	}

}
