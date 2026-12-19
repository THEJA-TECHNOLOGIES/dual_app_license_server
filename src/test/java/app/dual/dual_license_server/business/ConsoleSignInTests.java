package app.dual.dual_license_server.business;

import static app.dual.dual_license_server.auth.AuthTestSupport.device;
import static app.dual.dual_license_server.auth.AuthTestSupport.googleToken;
import static app.dual.dual_license_server.auth.AuthTestSupport.randomEmail;
import static app.dual.dual_license_server.auth.AuthTestSupport.randomIp;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.test.web.reactive.server.WebTestClient;

import app.dual.dual_license_server.common.Hashes;
import app.dual.dual_license_server.device.Device.Platform;
import app.dual.dual_license_server.device.DeviceRepository;

/** {@code client: CONSOLE} email sign-in for Owner, Admin and Billing members, and joining from the console. */
class ConsoleSignInTests extends BusinessTestBase {

	@Autowired
	DeviceRepository devices;

	@Test
	void ownerAdminAndBillingGetACode() {
		Session owner = ownerOf("business-pro", 10);
		for (String email : List.of(owner.email(), member(owner, "ADMIN").email(), billing(owner).email())) {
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
		start(owner.email(), "SIGN_UP", "CONSOLE").expectStatus().isForbidden();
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

	@Test
	void invitedAdminJoinsFromTheConsole() throws Exception {
		Session owner = ownerOf("business-pro", 10);
		String email = randomEmail();
		invite(owner, List.of(email), "ADMIN").expectStatus().isOk();
		start(email, "SIGN_UP", "CONSOLE").expectStatus().isAccepted();
		verify(email, "CONSOLE", "Console Name", null).expectStatus().isBadRequest()
			.expectBody().jsonPath("$.errors[0].field").isEqualTo("inviteToken");
		Session admin = session(verify(email, "CONSOLE", "Console Name", sender().lastInviteToken(email)).expectStatus().isOk()
			.expectBody(String.class).returnResult().getResponseBody(), email);
		assertThat(admin.claims().getStringClaim("brole")).isEqualTo("ADMIN");
		assertThat(admin.claims().getStringClaim("biz")).isEqualTo(this.members.findByUserId(owner.userId()).block().businessId());
		assertThat(this.devices.findById(admin.deviceId()).block().platform()).isEqualTo(Platform.WEB);
		assertThat(this.users.findById(admin.userId()).block().displayName()).isEqualTo("Console Name");
		get("/v1/business/members", admin).expectStatus().isOk();
	}

	@Test
	void onboardedOwnerJoinsFromTheConsole() throws Exception {
		Onboarded b = onboard("business-free", 0, true);
		this.client.get().uri("/v1/business/invites/" + b.inviteToken()).exchange().expectStatus().isOk().expectBody()
			.jsonPath("$.status").isEqualTo("VALID")
			.jsonPath("$.businessRole").isEqualTo("OWNER");
		start(b.ownerEmail(), "SIGN_UP", "CONSOLE").expectStatus().isAccepted();
		Session owner = session(verify(b.ownerEmail(), "CONSOLE", "Console Owner", b.inviteToken()).expectStatus().isOk()
			.expectBody(String.class).returnResult().getResponseBody(), b.ownerEmail());
		assertThat(owner.claims().getStringClaim("biz")).isEqualTo(b.businessId());
		assertThat(owner.claims().getStringClaim("brole")).isEqualTo("OWNER");
		assertThat(this.devices.findById(owner.deviceId()).block().platform()).isEqualTo(Platform.WEB);
		get("/v1/business", owner).expectStatus().isOk();
	}

	@Test
	void consoleSignUpNeedsAPendingInviteGivingConsoleAccess() {
		Session owner = ownerOf("business-pro", 10);
		String none = randomEmail();
		String expired = randomEmail();
		String used = randomEmail();
		String plain = randomEmail();
		invite(owner, List.of(expired, used), "ADMIN").expectStatus().isOk();
		invite(owner, List.of(plain), null).expectStatus().isOk();
		String businessId = this.members.findByUserId(owner.userId()).block().businessId();
		this.mongo.updateFirst(Query.query(
				Criteria.where("emailHash").is(Hashes.sha256(expired))
					.and("businessId").is(businessId)),
				Update.update("expiresAt", Instant.now().minusSeconds(60)),
				BusinessInvite.class).block();
		googleSignUp(used);
		for (String email : List.of(none, expired, used, plain)) {
			start(email, "SIGN_UP", "CONSOLE").expectStatus().isForbidden()
				.expectBody().jsonPath("$.type").isEqualTo("/problems/not-business-admin");
		}
		assertThat(sender().lastCode(none)).isNull();
		assertThat(sender().lastCode(plain)).isNull();
	}

}
