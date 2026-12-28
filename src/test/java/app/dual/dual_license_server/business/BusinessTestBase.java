package app.dual.dual_license_server.business;

import static app.dual.dual_license_server.auth.AuthTestSupport.device;
import static app.dual.dual_license_server.auth.AuthTestSupport.googleToken;
import static app.dual.dual_license_server.auth.AuthTestSupport.randomEmail;
import static app.dual.dual_license_server.auth.AuthTestSupport.randomIp;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.jayway.jsonpath.JsonPath;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.context.annotation.Import;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.reactive.server.WebTestClient;

import app.dual.dual_license_server.TestcontainersConfiguration;
import app.dual.dual_license_server.auth.AuthTestSupport;
import app.dual.dual_license_server.auth.IdTokenDecoders;
import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.notification.CapturingEmailSender;
import app.dual.dual_license_server.notification.EmailSender;
import app.dual.dual_license_server.user.UserRepository;

/** Shared setup for the Business tests: dev onboarding on, Google tokens and emails captured. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = { "app.trust-proxy=true",
		"app.auth.google.client-ids=test-client.apps.googleusercontent.com", "app.auth.apple.audiences=app.dual.test",
		"app.dev-tools.enabled=true" })
@AutoConfigureWebTestClient
@Import(TestcontainersConfiguration.class)
abstract class BusinessTestBase {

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
	ReactiveMongoTemplate mongo;

	@Autowired
	UserRepository users;

	@Autowired
	BusinessRepository businesses;

	@Autowired
	BusinessMemberRepository members;

	@Autowired
	BusinessInviteRepository invites;

	@Autowired
	BusinessService plansOf;

	record Onboarded(String businessId, String ownerEmail, String inviteToken) {
	}

	record Session(String userId, String deviceId, String access, String refresh, String email) {

		JWTClaimsSet claims() throws Exception {
			return SignedJWT.parse(this.access).getJWTClaimsSet();
		}

	}

	CapturingEmailSender sender() {
		return (CapturingEmailSender) this.emailSender;
	}

	/** Onboards a Business and puts it on the plan and seats, as if it had paid. */
	Onboarded onboard(String planCode, int seats, boolean ownerUsesSeat) {
		Onboarded b = onboardOnly(ownerUsesSeat);
		this.plansOf.applyPlan(this.businesses.findById(b.businessId()).block(), planCode, seats).block();
		return b;
	}

	/** Onboards a Business and nothing more: it is on the free plan. */
	Onboarded onboardOnly(boolean ownerUsesSeat) {
		String email = randomEmail();
		Map<String, Object> body = new HashMap<>();
		body.put("name", "Acme " + Ids.newId().substring(0, 8));
		body.put("ownerEmail", email);
		body.put("ownerName", "Owner Name");
		body.put("ownerUsesSeat", ownerUsesSeat);
		String response = this.client.post().uri("/dev/businesses").bodyValue(body).exchange()
			.expectStatus().isCreated().expectBody(String.class).returnResult().getResponseBody();
		return new Onboarded(JsonPath.read(response, "$.businessId"), email, JsonPath.read(response, "$.inviteToken"));
	}

	WebTestClient.ResponseSpec google(String email, String intent, String installId, String inviteToken) {
		return google("g-" + email, email, intent, installId, inviteToken);
	}

	WebTestClient.ResponseSpec google(String sub, String email, String intent, String installId, String inviteToken) {
		Map<String, Object> body = new HashMap<>();
		body.put("idToken", googleToken(sub, email, true));
		body.put("device", device(installId));
		body.put("intent", intent);
		if (inviteToken != null) {
			body.put("inviteToken", inviteToken);
		}
		return this.client.post().uri("/v1/auth/oauth/google").header("X-Forwarded-For", randomIp()).bodyValue(body).exchange();
	}

	static Session session(String body, String email) {
		return new Session(JsonPath.read(body, "$.user.id"), JsonPath.read(body, "$.device.id"), JsonPath.read(body, "$.accessToken"),
				JsonPath.read(body, "$.refreshToken"), email);
	}

	Session googleSignUp(String email) {
		return session(google(email, "SIGN_UP", "install-a", null).expectStatus().isOk().expectBody(String.class)
			.returnResult().getResponseBody(), email);
	}

	Session googleSignIn(String email, String installId) {
		return session(google(email, "SIGN_IN", installId, null).expectStatus().isOk().expectBody(String.class)
			.returnResult().getResponseBody(), email);
	}

	/** Onboards a Business and signs its Owner up with Google. */
	Session ownerOf(String planCode, int seats) {
		return googleSignUp(onboard(planCode, seats, true).ownerEmail());
	}

	WebTestClient.ResponseSpec invite(Session caller, List<String> emails, String role) {
		Map<String, Object> body = new HashMap<>();
		body.put("emails", emails);
		body.put("businessRole", role);
		return this.client.post().uri("/v1/business/invites").headers(h -> h.setBearerAuth(caller.access())).bodyValue(body).exchange();
	}

	/** The Owner (or an Admin) invites a new email with {@code role}; that person signs up with Google. */
	Session member(Session inviter, String role) {
		String email = randomEmail();
		invite(inviter, List.of(email), role).expectStatus().isOk();
		return googleSignUp(email);
	}

	WebTestClient.ResponseSpec get(String uri, Session s) {
		return this.client.get().uri(uri).headers(h -> h.setBearerAuth(s.access())).exchange();
	}

	WebTestClient.ResponseSpec post(String uri, Session s, Object body) {
		return this.client.post().uri(uri).headers(h -> h.setBearerAuth(s.access())).bodyValue(body).exchange();
	}

	WebTestClient.ResponseSpec patch(String uri, Session s, Object body) {
		return this.client.patch().uri(uri).headers(h -> h.setBearerAuth(s.access())).bodyValue(body).exchange();
	}

	WebTestClient.ResponseSpec put(String uri, Session s, Object body) {
		return this.client.put().uri(uri).headers(h -> h.setBearerAuth(s.access())).bodyValue(body).exchange();
	}

	WebTestClient.ResponseSpec delete(String uri, Session s) {
		return this.client.delete().uri(uri).headers(h -> h.setBearerAuth(s.access())).exchange();
	}

	WebTestClient.ResponseSpec refresh(Session s) {
		return this.client.post().uri("/v1/auth/refresh").bodyValue(Map.of("refreshToken", s.refresh())).exchange();
	}

	WebTestClient.ResponseSpec start(String email, String intent, String client) {
		Map<String, Object> body = new HashMap<>(Map.of("email", email, "intent", intent));
		if (client != null) {
			body.put("client", client);
		}
		return this.client.post().uri("/v1/auth/email/start").header("X-Forwarded-For", randomIp()).bodyValue(body).exchange();
	}

	WebTestClient.ResponseSpec verify(String email, String client, String displayName, String inviteToken) {
		Map<String, Object> body = new HashMap<>(Map.of("email", email, "code", sender().lastCode(email), "device", device("browser-1")));
		body.put("client", client);
		body.put("displayName", displayName);
		body.put("inviteToken", inviteToken);
		return this.client.post().uri("/v1/auth/email/verify").header("X-Forwarded-For", randomIp()).bodyValue(body).exchange();
	}

	Session consoleSignIn(String email) {
		start(email, "SIGN_IN", "CONSOLE").expectStatus().isAccepted();
		return session(verify(email, "CONSOLE", null, null).expectStatus().isOk().expectBody(String.class).returnResult()
			.getResponseBody(), email);
	}

	/** Joins from the console with the invite last sent to {@code email}. */
	Session consoleSignUp(String email) {
		start(email, "SIGN_UP", "CONSOLE").expectStatus().isAccepted();
		return session(verify(email, "CONSOLE", "Console Name", sender().lastInviteToken(email)).expectStatus().isOk()
			.expectBody(String.class).returnResult().getResponseBody(), email);
	}

	/** The Owner invites a Billing member, who joins from the console (Billing never uses Dual App). */
	Session billing(Session owner) {
		String email = randomEmail();
		invite(owner, List.of(email), "BILLING").expectStatus().isOk();
		return consoleSignUp(email);
	}

	static Map<String, Object> roleBody(String role) {
		Map<String, Object> body = new HashMap<>();
		body.put("businessRole", role);
		return body;
	}

}
