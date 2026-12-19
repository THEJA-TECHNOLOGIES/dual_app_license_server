package app.dual.dual_license_server.admin;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.test.web.reactive.server.EntityExchangeResult;

/** The admin refresh token lives only in an HttpOnly cookie; refresh and logout need Origin and X-Theja-Admin. */
class AdminRefreshCookieTests extends AdminTestBase {

	static void assertFlags(ResponseCookie cookie) {
		assertThat(cookie.isHttpOnly()).isTrue();
		assertThat(cookie.isSecure()).isTrue();
		assertThat(cookie.getSameSite()).isEqualTo("Strict");
		assertThat(cookie.getPath()).isEqualTo("/admin/v1/auth");
		assertThat(cookie.getDomain()).isNull();
	}

	static void assertCleared(EntityExchangeResult<?> result) {
		ResponseCookie cookie = refreshCookie(result);
		assertThat(cookie).isNotNull();
		assertFlags(cookie);
		assertThat(cookie.getValue()).isEmpty();
		assertThat(cookie.getMaxAge()).isEqualTo(Duration.ZERO);
	}

	@Test
	void totpSetsAnHttpOnlyCookieAndTheBodyHasNoRefreshToken() {
		Staff member = insertStaff(StaffRole.VIEWER, Staff.Status.ACTIVE);
		EntityExchangeResult<byte[]> result = totpStep(pendingToken(member.email()), nextCode(secretOf(member)))
			.expectStatus().isOk()
			.expectBody()
			.jsonPath("$.accessToken").isNotEmpty()
			.jsonPath("$.accessTokenExpiresAt").isNotEmpty()
			.jsonPath("$.refreshToken").doesNotExist()
			.returnResult();
		ResponseCookie cookie = refreshCookie(result);
		assertFlags(cookie);
		assertThat(cookie.getValue()).isNotBlank();
		assertThat(cookie.getMaxAge()).isPositive().isLessThanOrEqualTo(Duration.ofHours(8));
	}

	@Test
	void refreshRotatesTheCookieAndRefusesTheOldOne() {
		Signed member = signedIn(StaffRole.VIEWER);
		EntityExchangeResult<byte[]> result = refresh(member.refresh()).expectStatus().isOk()
			.expectBody().jsonPath("$.refreshToken").doesNotExist().returnResult();
		ResponseCookie next = refreshCookie(result);
		assertFlags(next);
		assertThat(next.getValue()).isNotEqualTo(member.refresh());
		assertThat(next.getMaxAge()).isPositive().isLessThanOrEqualTo(Duration.ofHours(8));
		assertCleared(refresh(member.refresh()).expectStatus().isUnauthorized().expectBody()
			.jsonPath("$.type").isEqualTo("/problems/admin-session-expired").returnResult());
		refresh(next.getValue()).expectStatus().isOk();
	}

	@Test
	void refreshWithoutACookieOrAfterTheSessionEndedIsRefusedAndClearsIt() {
		assertCleared(this.client.post().uri("/admin/v1/auth/refresh").header(HttpHeaders.ORIGIN, SITE_ORIGIN)
			.header("X-Theja-Admin", "1").exchange()
			.expectStatus().isUnauthorized().expectBody().jsonPath("$.type").isEqualTo("/problems/admin-session-expired")
			.returnResult());

		Signed idle = signedIn(StaffRole.VIEWER);
		this.mongo.updateFirst(Query.query(Criteria.where("staffId").is(idle.staffId())),
				new Update().set("lastUsedAt", CLOCK.instant().minus(Duration.ofMinutes(31))), StaffSession.class).block();
		assertCleared(refresh(idle.refresh()).expectStatus().isUnauthorized().expectBody().returnResult());
	}

	@Test
	void cookieEndpointsNeedTheHeaderAndAnAllowedOrigin() {
		Signed member = signedIn(StaffRole.VIEWER);
		for (String path : new String[] { "/admin/v1/auth/refresh", "/admin/v1/auth/logout" }) {
			this.client.post().uri(path).header(HttpHeaders.ORIGIN, SITE_ORIGIN).cookie(REFRESH_COOKIE, member.refresh())
				.exchange().expectStatus().isForbidden().expectBody().jsonPath("$.type").isEqualTo("/problems/forbidden");
			this.client.post().uri(path).header(HttpHeaders.ORIGIN, "https://evil.example").header("X-Theja-Admin", "1")
				.cookie(REFRESH_COOKIE, member.refresh())
				.exchange().expectStatus().isForbidden();
			this.client.post().uri(path).header("X-Theja-Admin", "1").cookie(REFRESH_COOKIE, member.refresh())
				.exchange().expectStatus().isForbidden().expectBody().jsonPath("$.type").isEqualTo("/problems/forbidden");
		}
		// Refused requests changed nothing: the session still refreshes.
		refresh(member.refresh()).expectStatus().isOk();
	}

	@Test
	void logoutClearsTheCookieAndEndsTheAccessToken() {
		Signed member = signedIn(StaffRole.VIEWER);
		get("/admin/v1/search?q=ab", member).expectStatus().isOk();
		assertCleared(logout(member.refresh()).expectStatus().isNoContent().expectBody().returnResult());
		get("/admin/v1/search?q=ab", member).expectStatus().isUnauthorized();
		assertCleared(this.client.post().uri("/admin/v1/auth/logout").header(HttpHeaders.ORIGIN, SITE_ORIGIN)
			.header("X-Theja-Admin", "1").exchange().expectStatus().isNoContent().expectBody().returnResult());
	}

	@Test
	void onlyAdminCorsAllowsCredentials() {
		this.client.options().uri("/admin/v1/auth/refresh")
			.header(HttpHeaders.ORIGIN, SITE_ORIGIN)
			.header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
			.header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "X-Theja-Admin")
			.exchange()
			.expectStatus().isOk()
			.expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, SITE_ORIGIN)
			.expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true");
		this.client.options().uri("/v1/me")
			.header(HttpHeaders.ORIGIN, SITE_ORIGIN)
			.header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET")
			.header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "Authorization")
			.exchange()
			.expectStatus().isOk()
			.expectHeader().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS);
	}

}
