package app.dual.dual_license_server.business;

import static app.dual.dual_license_server.auth.AuthTestSupport.randomEmail;

import java.util.Map;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;

/** Dual App reporting which devices use a workspace linked account. */
class DevicesUsingTests extends BusinessTestBase {

	String workspace(Session owner, String name) {
		return JsonPath.read(post("/v1/business/workspaces", owner, Map.of("name", name)).expectStatus().isCreated()
			.expectBody(String.class).returnResult().getResponseBody(), "$.id");
	}

	String account(Session owner, String workspaceId) {
		return JsonPath.read(post("/v1/business/workspaces/" + workspaceId + "/linked-accounts", owner,
				Map.of("label", "WA", "type", "WHATSAPP")).expectStatus().isCreated().expectBody(String.class).returnResult()
			.getResponseBody(), "$.id");
	}

	void grant(Session owner, String workspaceId, Session member) {
		put("/v1/business/workspaces/" + workspaceId + "/members/" + member.userId(), owner, Map.of("role", "MEMBER"))
			.expectStatus().is2xxSuccessful();
	}

	@Test
	void putAndDeleteAreIdempotentAndCounted() {
		Session owner = ownerOf("business-pro", 5);
		Session plain = member(owner, null);
		String ws = workspace(owner, "Shop");
		String id = account(owner, ws);
		grant(owner, ws, plain);
		Session second = googleSignIn(plain.email(), "install-b");

		put("/v1/linked-accounts/" + id + "/device", plain, Map.of()).expectStatus().isNoContent();
		put("/v1/linked-accounts/" + id + "/device", plain, Map.of()).expectStatus().isNoContent();
		put("/v1/linked-accounts/" + id + "/device", second, Map.of()).expectStatus().isNoContent();
		get("/v1/business/linked-accounts", owner).expectBody().jsonPath("$[0].devicesUsing").isEqualTo(2);
		patch("/v1/business/linked-accounts/" + id, owner, Map.of("label", "WA main")).expectStatus().isOk().expectBody()
			.jsonPath("$.devicesUsing").isEqualTo(2);

		delete("/v1/linked-accounts/" + id + "/device", second).expectStatus().isNoContent();
		delete("/v1/linked-accounts/" + id + "/device", second).expectStatus().isNoContent();
		get("/v1/business/linked-accounts", owner).expectBody().jsonPath("$[0].devicesUsing").isEqualTo(1);
	}

	@Test
	void rowsGoWhenTheDeviceIsRevokedOrTheAccountDeleted() {
		Session owner = ownerOf("business-pro", 5);
		Session plain = member(owner, null);
		String ws = workspace(owner, "Shop");
		String id = account(owner, ws);
		String other = account(owner, ws);
		grant(owner, ws, plain);
		put("/v1/linked-accounts/" + id + "/device", plain, Map.of()).expectStatus().isNoContent();
		put("/v1/linked-accounts/" + id + "/device", owner, Map.of()).expectStatus().isNoContent();
		put("/v1/linked-accounts/" + other + "/device", owner, Map.of()).expectStatus().isNoContent();

		delete("/v1/devices/" + plain.deviceId(), plain).expectStatus().isNoContent();
		get("/v1/business/linked-accounts", owner).expectBody()
			.jsonPath("$[?(@.id == '" + id + "')].devicesUsing").isEqualTo(1);

		delete("/v1/business/linked-accounts/" + other, owner).expectStatus().isNoContent();
		// A recreated row for the deleted account is impossible (404) and the count is gone with it.
		put("/v1/linked-accounts/" + other + "/device", owner, Map.of()).expectStatus().isNotFound();
		Session again = googleSignIn(plain.email(), "install-c");
		post("/v1/business/members/" + plain.userId() + "/wipe", owner, Map.of()).expectStatus().isOk();
		get("/v1/business/linked-accounts", owner).expectBody().jsonPath("$[0].devicesUsing").isEqualTo(1);
		put("/v1/linked-accounts/" + id + "/device", again, Map.of()).expectStatus().isUnauthorized();
	}

	@Test
	void consoleIs400AndOthersCannot() {
		Session owner = ownerOf("business-pro", 5);
		Session plain = member(owner, null);
		String ws = workspace(owner, "Shop");
		String id = account(owner, ws);
		put("/v1/linked-accounts/" + id + "/device", consoleSignIn(owner.email()), Map.of()).expectStatus().isBadRequest();
		put("/v1/linked-accounts/" + id + "/device", plain, Map.of()).expectStatus().isNotFound();
		put("/v1/linked-accounts/" + id + "/device", googleSignUp(randomEmail()), Map.of()).expectStatus().isForbidden()
			.expectBody().jsonPath("$.type").isEqualTo("/problems/business-role-required");
		put("/v1/linked-accounts/" + id + "/device", ownerOf("business-pro", 5), Map.of()).expectStatus().isNotFound();
	}

}
