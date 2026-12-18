package app.dual.dual_license_server.admin;

import static app.dual.dual_license_server.auth.AuthTestSupport.randomEmail;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Map;

import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

/** Token audiences, refresh rotation, idle and absolute session limits, logout. */
class AdminTokenTests extends AdminTestBase {

	@Test
	void adminTokensWorkOnlyOnAdminAndUserTokensOnlyOnV1() throws Exception {
		Signed owner = signedIn(StaffRole.OWNER);
		AppUser user = appUser(randomEmail());
		assertThat(SignedJWT.parse(owner.access()).getJWTClaimsSet().getAudience()).containsExactly("admin");
		assertThat(SignedJWT.parse(owner.access()).getJWTClaimsSet().getStringClaim("role")).isEqualTo("OWNER");
		assertThat(SignedJWT.parse(user.access()).getJWTClaimsSet().getAudience()).containsExactly("app");

		get("/admin/v1/staff", owner).expectStatus().isOk();
		this.client.get().uri("/v1/me").headers(h -> h.setBearerAuth(owner.access())).exchange().expectStatus().isUnauthorized();
		this.client.get().uri("/v1/me").headers(h -> h.setBearerAuth(user.access())).exchange().expectStatus().isOk();
		this.client.get().uri("/admin/v1/users").headers(h -> h.setBearerAuth(user.access())).exchange().expectStatus().isUnauthorized();
		this.client.get().uri("/admin/v1/users").exchange().expectStatus().isUnauthorized();
	}

	@Test
	void refreshRotatesTheRefreshToken() {
		Signed member = signedIn(StaffRole.VIEWER);
		String next = com.jayway.jsonpath.JsonPath.read(refresh(member.refresh()).expectStatus().isOk().expectBody(String.class)
			.returnResult().getResponseBody(), "$.refreshToken");
		refresh(member.refresh()).expectStatus().isUnauthorized().expectBody()
			.jsonPath("$.type").isEqualTo("/problems/admin-session-expired");
		refresh(next).expectStatus().isOk();
	}

	@Test
	void aSessionEndsAfter30IdleMinutesOrEightHours() {
		Signed idle = signedIn(StaffRole.VIEWER);
		this.mongo.updateFirst(Query.query(Criteria.where("staffId").is(idle.staffId())),
				new Update().set("lastUsedAt", CLOCK.instant().minus(Duration.ofMinutes(31))), StaffSession.class).block();
		refresh(idle.refresh()).expectStatus().isUnauthorized().expectBody()
			.jsonPath("$.type").isEqualTo("/problems/admin-session-expired");

		Signed old = signedIn(StaffRole.VIEWER);
		this.mongo.updateFirst(Query.query(Criteria.where("staffId").is(old.staffId())),
				new Update().set("expiresAt", CLOCK.instant().minusSeconds(1)), StaffSession.class).block();
		refresh(old.refresh()).expectStatus().isUnauthorized();
		get("/admin/v1/search?q=ab", old).expectStatus().isUnauthorized();
	}

	@Test
	void logoutEndsTheSessionAtOnce() {
		Signed member = signedIn(StaffRole.VIEWER);
		get("/admin/v1/search?q=ab", member).expectStatus().isOk();
		this.client.post().uri("/admin/v1/auth/logout").bodyValue(Map.of("refreshToken", member.refresh())).exchange()
			.expectStatus().isNoContent();
		get("/admin/v1/search?q=ab", member).expectStatus().isUnauthorized();
		refresh(member.refresh()).expectStatus().isUnauthorized();
	}

}
