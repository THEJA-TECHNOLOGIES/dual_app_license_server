package app.dual.dual_license_server.business;

import static app.dual.dual_license_server.auth.AuthTestSupport.randomEmail;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.jayway.jsonpath.JsonPath;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;

/** The Business policy: endpoints, enforcement and what members get. */
class PolicyTests extends BusinessTestBase {

	static Map<String, Object> policy(boolean lock, List<String> types, Integer max) {
		Map<String, Object> body = new HashMap<>(Map.of("requireLock", lock, "allowedTypes", types));
		body.put("maxDevicesPerMember", max);
		return body;
	}

	@Test
	void adminsReadAndReplaceThePolicyWithinBounds() {
		Session owner = ownerOf("business-free", 0);
		get("/v1/business/policy", owner).expectStatus().isOk().expectBody()
			.jsonPath("$.requireLock").isEqualTo(false)
			.jsonPath("$.allowedTypes.length()").isEqualTo(5)
			.jsonPath("$.maxDevicesPerMember").isEmpty();
		put("/v1/business/policy", owner, policy(true, List.of("WHATSAPP"), 2)).expectStatus().isBadRequest()
			.expectBody().jsonPath("$.errors[0].field").isEqualTo("maxDevicesPerMember");
		put("/v1/business/policy", owner, policy(true, List.of("WHATSAPP"), 0)).expectStatus().isBadRequest();
		put("/v1/business/policy", owner, policy(true, List.of(), null)).expectStatus().isBadRequest();
		put("/v1/business/policy", owner, policy(true, List.of("WHATSAPP"), 1)).expectStatus().isOk().expectBody()
			.jsonPath("$.requireLock").isEqualTo(true).jsonPath("$.maxDevicesPerMember").isEqualTo(1);

		Session pro = ownerOf("business-pro", 10);
		Session admin = member(pro, "ADMIN");
		put("/v1/business/policy", admin, policy(false, List.of("WHATSAPP"), 50)).expectStatus().isOk();
		Session plain = member(pro, null);
		get("/v1/business/policy", plain).expectStatus().isForbidden();
		put("/v1/business/policy", plain, policy(false, List.of("WHATSAPP"), null)).expectStatus().isForbidden()
			.expectBody().jsonPath("$.type").isEqualTo("/problems/business-role-required");
		get("/v1/business/policy", billing(pro)).expectStatus().isForbidden();
	}

	@Test
	void allowedTypesBlockOnlyNewLinkedAccounts() {
		Session owner = ownerOf("business-pro", 10);
		String ws = JsonPath.read(post("/v1/business/workspaces", owner, Map.of("name", "Bakery")).expectStatus().isCreated()
			.expectBody(String.class).returnResult().getResponseBody(), "$.id");
		post("/v1/business/workspaces/" + ws + "/linked-accounts", owner, Map.of("label", "WA", "type", "WHATSAPP"))
			.expectStatus().isCreated();
		put("/v1/business/policy", owner, policy(false, List.of("INSTAGRAM"), null)).expectStatus().isOk();

		post("/v1/business/workspaces/" + ws + "/linked-accounts", owner, Map.of("label", "WA2", "type", "WHATSAPP"))
			.expectStatus().isEqualTo(409).expectBody().jsonPath("$.type").isEqualTo("/problems/type-not-allowed");
		post("/v1/business/workspaces/" + ws + "/linked-accounts", owner, Map.of("label", "IG", "type", "INSTAGRAM"))
			.expectStatus().isCreated();
		get("/v1/business/linked-accounts?workspaceId=" + ws, owner).expectBody().jsonPath("$.length()").isEqualTo(2);
		get("/v1/business/workspaces/" + ws, owner).expectBody().jsonPath("$.allowedTypes.length()").isEqualTo(5);

		post("/v1/business/workspaces", owner, Map.of("name", "Cafe", "allowedTypes", List.of("WHATSAPP"))).expectStatus().isBadRequest()
			.expectBody().jsonPath("$.errors[0].field").isEqualTo("allowedTypes");
		post("/v1/business/workspaces", owner, Map.of("name", "Cafe")).expectStatus().isCreated().expectBody()
			.jsonPath("$.allowedTypes").isEqualTo(List.of("INSTAGRAM"));
		patch("/v1/business/workspaces/" + ws, owner, Map.of("allowedTypes", List.of("WHATSAPP"))).expectStatus().isBadRequest();
	}

	@Test
	void memberDeviceLimitIsTheSmallerNumber() {
		Session owner = ownerOf("business-pro", 10);
		Session plain = member(owner, null);
		put("/v1/business/policy", owner, policy(false, List.of("WHATSAPP"), 1)).expectStatus().isOk();
		google(plain.email(), "SIGN_IN", "install-a", null).expectStatus().isOk();
		google(plain.email(), "SIGN_IN", "install-b", null).expectStatus().isEqualTo(409).expectBody()
			.jsonPath("$.type").isEqualTo("/problems/device-limit")
			.jsonPath("$.devices.length()").isEqualTo(1);
		// Raising it again lets the second device in; lowering it signed nobody out.
		put("/v1/business/policy", owner, policy(false, List.of("WHATSAPP"), 2)).expectStatus().isOk();
		google(plain.email(), "SIGN_IN", "install-b", null).expectStatus().isOk();
		put("/v1/business/policy", owner, policy(false, List.of("WHATSAPP"), 1)).expectStatus().isOk();
		get("/v1/me", plain).expectStatus().isOk();
	}

	@Test
	void membersGetThePolicyAndPersonalTokensDoNot() throws Exception {
		Session owner = ownerOf("business-plus", 10);
		Session plain = member(owner, null);
		put("/v1/business/policy", owner, policy(true, List.of("WHATSAPP", "INSTAGRAM"), 3)).expectStatus().isOk();
		String license = post("/v1/licenses", plain, Map.of()).expectStatus().isOk().expectBody(String.class).returnResult()
			.getResponseBody();
		Map<String, Object> pol = SignedJWT.parse(JsonPath.read(license, "$.license")).getJWTClaimsSet().getJSONObjectClaim("pol");
		assertThat(pol).containsEntry("requireLock", true).containsEntry("allowedTypes", List.of("INSTAGRAM", "WHATSAPP"));
		get("/v1/me", plain).expectStatus().isOk().expectBody()
			.jsonPath("$.business.policy.requireLock").isEqualTo(true)
			.jsonPath("$.business.policy.maxDevicesPerMember").isEqualTo(3)
			.jsonPath("$.business.policy.allowedTypes.length()").isEqualTo(2);

		Session personal = googleSignUp(randomEmail());
		String personalLicense = post("/v1/licenses", personal, Map.of()).expectStatus().isOk().expectBody(String.class)
			.returnResult().getResponseBody();
		assertThat(SignedJWT.parse(JsonPath.read(personalLicense, "$.license")).getJWTClaimsSet().getClaim("pol")).isNull();
	}

}
