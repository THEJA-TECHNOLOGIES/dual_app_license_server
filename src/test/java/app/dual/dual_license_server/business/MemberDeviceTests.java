package app.dual.dual_license_server.business;

import static app.dual.dual_license_server.auth.AuthTestSupport.randomEmail;

import java.util.List;
import java.util.Map;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;

/** Admins on members' devices: detail, sign-out, sign-out-all, remote wipe. */
class MemberDeviceTests extends BusinessTestBase {

	@Test
	void memberDetailShowsProfileRolesDevicesAndLimit() {
		Session owner = ownerOf("business-pro", 5);
		Session plain = member(owner, null);
		get("/v1/business/members/" + plain.userId(), owner).expectBody().jsonPath("$.deviceLimit").isEqualTo(-1);
		put("/v1/business/policy", owner, PolicyTests.policy(false, List.of("WHATSAPP"), 2)).expectStatus().isOk();
		get("/v1/business/members/" + plain.userId(), owner).expectStatus().isOk().expectBody()
			.jsonPath("$.userId").isEqualTo(plain.userId())
			.jsonPath("$.name").isNotEmpty()
			.jsonPath("$.email").isEqualTo(plain.email())
			.jsonPath("$.status").isEqualTo("ACTIVE")
			.jsonPath("$.businessRole").isEmpty()
			.jsonPath("$.joinedAt").isNotEmpty()
			.jsonPath("$.lastActiveDay").isNotEmpty()
			.jsonPath("$.workspaceRoles").isArray()
			.jsonPath("$.devices.length()").isEqualTo(1)
			.jsonPath("$.devices[0].id").isEqualTo(plain.deviceId())
			.jsonPath("$.devices[0].platform").isEqualTo("ANDROID")
			.jsonPath("$.devices[0].wipeRequestedAt").isEmpty()
			.jsonPath("$.deviceLimit").isEqualTo(2);
		get("/v1/business/members/" + plain.userId(), member(owner, null)).expectStatus().isForbidden();
		get("/v1/business/members/" + googleSignUp(randomEmail()).userId(), owner).expectStatus().isNotFound();
	}

	@Test
	void signOutOneDeviceAndAllAppDevicesKeepsConsoleSessions() {
		Session owner = ownerOf("business-pro", 5);
		Session admin = member(owner, "ADMIN");
		Session second = googleSignIn(admin.email(), "install-b");
		Session console = consoleSignIn(admin.email());

		post("/v1/business/members/" + admin.userId() + "/devices/" + console.deviceId() + "x/sign-out", owner, Map.of())
			.expectStatus().isNotFound();
		post("/v1/business/members/" + admin.userId() + "/devices/" + admin.deviceId() + "/sign-out", owner, Map.of())
			.expectStatus().isNoContent();
		get("/v1/me", admin).expectStatus().isUnauthorized();
		get("/v1/me", second).expectStatus().isOk();
		refresh(admin).expectStatus().isForbidden().expectBody().jsonPath("$.type").isEqualTo("/problems/device-removed");

		post("/v1/business/members/" + admin.userId() + "/sign-out-all", owner, Map.of()).expectStatus().isNoContent();
		get("/v1/me", second).expectStatus().isUnauthorized();
		get("/v1/me", console).expectStatus().isOk();
		refresh(second).expectStatus().isUnauthorized();
	}

	@Test
	void protectionRules() {
		Session owner = ownerOf("business-pro", 5);
		Session admin = member(owner, "ADMIN");
		Session other = member(owner, "ADMIN");
		for (String action : new String[] { "/sign-out-all", "/wipe" }) {
			post("/v1/business/members/" + owner.userId() + action, admin, Map.of()).expectStatus().isEqualTo(409)
				.expectBody().jsonPath("$.type").isEqualTo("/problems/owner-change-not-allowed");
			post("/v1/business/members/" + other.userId() + action, admin, Map.of()).expectStatus().isForbidden();
		}
		post("/v1/business/members/" + owner.userId() + "/devices/" + owner.deviceId() + "/sign-out", admin, Map.of())
			.expectStatus().isEqualTo(409);
		post("/v1/business/members/" + member(owner, null).userId() + "/sign-out-all", billing(owner), Map.of())
			.expectStatus().isForbidden();
		// The Owner may act on themself.
		post("/v1/business/members/" + owner.userId() + "/sign-out-all", owner, Map.of()).expectStatus().isNoContent();
	}

	@Test
	void wipeRevokesDevicesAndRefreshSaysWipedUntilSignedInAgain() {
		Session owner = ownerOf("business-pro", 5);
		Session plain = member(owner, null);
		Session console = consoleSignInAsManager(owner, plain);
		post("/v1/business/members/" + plain.userId() + "/wipe", owner, Map.of()).expectStatus().isOk().expectBody()
			.jsonPath("$.length()").isEqualTo(1)
			.jsonPath("$[0].id").isEqualTo(plain.deviceId())
			.jsonPath("$[0].wipeRequestedAt").isNotEmpty();
		get("/v1/me", plain).expectStatus().isUnauthorized();
		get("/v1/me", console).expectStatus().isOk();
		get("/v1/business/members/" + plain.userId(), owner).expectBody()
			.jsonPath("$.devices.length()").isEqualTo(1)
			.jsonPath("$.devices[0].wipeDeliveredAt").isEmpty();

		refresh(plain).expectStatus().isForbidden().expectBody().jsonPath("$.type").isEqualTo("/problems/device-wiped");
		refresh(plain).expectStatus().isForbidden().expectBody().jsonPath("$.type").isEqualTo("/problems/device-wiped");
		get("/v1/business/members/" + plain.userId(), owner).expectBody().jsonPath("$.devices.length()").isEqualTo(0);
		get("/v1/business/members", owner).expectStatus().isOk().expectBody()
			.jsonPath("$.members[?(@.userId == '" + plain.userId() + "')].status").isEqualTo("ACTIVE");

		// Signing in again from the same install works and refreshes normally.
		Session again = googleSignIn(plain.email(), "install-a");
		refresh(again).expectStatus().isOk();
	}

	@Test
	void removeWipesAndSuspendDoesNot() {
		Session owner = ownerOf("business-pro", 5);
		Session suspended = member(owner, null);
		post("/v1/business/members/" + suspended.userId() + "/suspend", owner, Map.of("reason", "Leave")).expectStatus().isNoContent();
		refresh(suspended).expectBody().jsonPath("$.type").isEqualTo("/problems/member-suspended");
		post("/v1/licenses", suspended, Map.of()).expectStatus().isUnauthorized();
		post("/v1/business/members/" + suspended.userId() + "/resume", owner, Map.of()).expectStatus().isNoContent();
		// Suspended is not removed: after resuming, the old token is just signed out.
		refresh(suspended).expectStatus().isUnauthorized().expectBody().jsonPath("$.type").isEqualTo("/problems/token-reused");

		Session removed = member(owner, null);
		post("/v1/business/members/" + removed.userId() + "/remove", owner, Map.of()).expectStatus().isNoContent();
		refresh(removed).expectStatus().isForbidden().expectBody().jsonPath("$.type").isEqualTo("/problems/device-wiped");
	}

	/** Makes {@code plain} a workspace manager and signs them in to the console. */
	private Session consoleSignInAsManager(Session owner, Session plain) {
		String ws = JsonPath.read(post("/v1/business/workspaces", owner, Map.of("name", "Shop")).expectStatus()
			.isCreated().expectBody(String.class).returnResult().getResponseBody(), "$.id");
		put("/v1/business/workspaces/" + ws + "/members/" + plain.userId(), owner, Map.of("role", "MANAGER")).expectStatus()
			.is2xxSuccessful();
		return consoleSignIn(plain.email());
	}

}
