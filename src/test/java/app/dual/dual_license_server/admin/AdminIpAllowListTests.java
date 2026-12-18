package app.dual.dual_license_server.admin;

import static app.dual.dual_license_server.auth.AuthTestSupport.adminGoogleToken;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** {@code app.admin.allowed-ips} set: only those addresses reach {@code /admin/v1}; {@code /v1} is unaffected. */
@TestPropertySource(properties = "app.admin.allowed-ips=10.9.0.0/16,192.0.2.7")
class AdminIpAllowListTests extends AdminTestBase {

	@Test
	void onlyAllowedAddressesReachTheAdminApi() {
		Map<String, String> body = Map.of("idToken", adminGoogleToken(staffEmail(), "theja.in", true));
		this.client.post().uri("/admin/v1/auth/google").header("X-Forwarded-For", "10.8.0.1").bodyValue(body).exchange()
			.expectStatus().isForbidden().expectBody().jsonPath("$.type").isEqualTo("/problems/admin-ip-not-allowed");
		this.client.get().uri("/admin/v1/users").header("X-Forwarded-For", "203.0.113.9").exchange()
			.expectStatus().isForbidden().expectBody().jsonPath("$.type").isEqualTo("/problems/admin-ip-not-allowed");
		// Allowed: past the filter, so the usual answers.
		this.client.post().uri("/admin/v1/auth/google").header("X-Forwarded-For", "10.9.4.2").bodyValue(body).exchange()
			.expectStatus().isForbidden().expectBody().jsonPath("$.type").isEqualTo("/problems/admin-not-staff");
		this.client.get().uri("/admin/v1/users").header("X-Forwarded-For", "192.0.2.7").exchange().expectStatus().isUnauthorized();
		this.client.get().uri("/v1/me").header("X-Forwarded-For", "10.8.0.1").exchange().expectStatus().isUnauthorized();
	}

}
