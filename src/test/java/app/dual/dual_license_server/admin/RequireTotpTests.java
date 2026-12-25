package app.dual.dual_license_server.admin;

import static app.dual.dual_license_server.auth.AuthTestSupport.randomIp;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Map;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import app.dual.dual_license_server.common.Ids;

/** {@code app.admin.require-totp=true}: every staff member must have an authenticator. */
@TestPropertySource(properties = "app.admin.require-totp=true")
class RequireTotpTests extends AdminTestBase {

	@Test
	void anAuthenticatorCantBeSkippedOrRemoved() {
		Staff member = this.staff.insert(Staff.builder().id(Ids.newId()).email(staffEmail()).name("New Staff").role(StaffRole.VIEWER)
			.status(Staff.Status.INVITED).createdAt(Instant.now()).build()).block();
		String body = emailStep(member.email());
		assertThat((String) JsonPath.read(body, "$.next")).isEqualTo("ENROLL");
		String pending = JsonPath.read(body, "$.pendingToken");
		this.client.post().uri("/admin/v1/auth/skip-totp").header("X-Forwarded-For", randomIp())
			.bodyValue(Map.of("pendingToken", pending)).exchange().expectStatus().isForbidden().expectBody()
			.jsonPath("$.type").isEqualTo("/problems/totp-enrolment-required");
		totpStep(pending, nextCode(JsonPath.read(body, "$.secret"))).expectStatus().isOk();

		Signed signed = signIn(this.staff.findById(member.id()).block());
		delete("/admin/v1/me/totp", signed, Map.of("totpCode", nextCode(signed.secret()))).expectStatus().isEqualTo(409).expectBody()
			.jsonPath("$.type").isEqualTo("/problems/totp-required");
		assertThat(this.staff.findById(member.id()).block().totpSecretEnc()).isNotNull();
	}

}
