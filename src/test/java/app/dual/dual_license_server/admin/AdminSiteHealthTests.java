package app.dual.dual_license_server.admin;

import static app.dual.dual_license_server.auth.AuthTestSupport.randomEmail;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpHeaders;

import app.dual.dual_license_server.business.AuditEvent;
import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.device.Device;
import app.dual.dual_license_server.linkedaccount.LinkedAccount;
import app.dual.dual_license_server.report.SiteFailure;

/** Site health aggregation and site support entries. */
class AdminSiteHealthTests extends AdminTestBase {

	void failure(String domain, String userId, SiteFailure.Kind kind, Device.Platform platform, String appVersion, Instant receivedAt) {
		this.mongo.insert(new SiteFailure(Ids.newId(), userId, "device-" + userId, LinkedAccount.Type.CUSTOM, domain, kind, "ERR_X",
				platform, "15", appVersion, "130.0", receivedAt.minusSeconds(5), receivedAt)).block();
	}

	static String domain() {
		return "s" + Ids.newId().substring(24).toLowerCase() + ".example.com";
	}

	@Test
	void aggregatesPerDomainInTheWindow() {
		String version = "t-" + Ids.newId().substring(24);
		String busy = domain();
		String quiet = domain();
		Instant now = Instant.now();
		failure(busy, "u1", SiteFailure.Kind.BLANK_PAGE, Device.Platform.ANDROID, version, now.minus(Duration.ofHours(1)));
		failure(busy, "u1", SiteFailure.Kind.LOAD_ERROR, Device.Platform.ANDROID, version, now.minus(Duration.ofHours(2)));
		failure(busy, "u2", SiteFailure.Kind.BLANK_PAGE, Device.Platform.IOS, version, now.minus(Duration.ofDays(1)));
		failure(quiet, "u3", SiteFailure.Kind.BLANK_PAGE, Device.Platform.ANDROID, version, now.minus(Duration.ofDays(2)));
		failure(quiet, "u3", SiteFailure.Kind.BLANK_PAGE, Device.Platform.ANDROID, version, now.minus(Duration.ofDays(10)));

		Signed viewer = signedIn(StaffRole.VIEWER);
		String body = get("/admin/v1/site-health?appVersion=" + version, viewer).expectStatus().isOk().expectBody(String.class)
			.returnResult().getResponseBody();
		assertThat((List<String>) JsonPath.read(body, "$.domains[*].domain")).containsExactly(busy, quiet);
		assertThat((Integer) JsonPath.read(body, "$.domains[0].count")).isEqualTo(3);
		assertThat((Integer) JsonPath.read(body, "$.domains[0].users")).isEqualTo(2);
		assertThat((Integer) JsonPath.read(body, "$.domains[0].byKind.BLANK_PAGE")).isEqualTo(2);
		assertThat((Integer) JsonPath.read(body, "$.domains[0].byPlatform.IOS")).isEqualTo(1);
		assertThat((String) JsonPath.read(body, "$.domains[0].topAppVersions[0].appVersion")).isEqualTo(version);
		assertThat((Integer) JsonPath.read(body, "$.domains[1].count")).isEqualTo(1);
		assertThat(body).doesNotContain("u1").doesNotContain("userId");

		get("/admin/v1/site-health?appVersion=" + version + "&platform=IOS", viewer).expectStatus().isOk().expectBody()
			.jsonPath("$.domains.length()").isEqualTo(1);
		get("/admin/v1/site-health?appVersion=" + version + "&from=" + now.minus(Duration.ofDays(30)), viewer).expectStatus().isOk()
			.expectBody().jsonPath("$.domains[1].count").isEqualTo(2);
		get("/admin/v1/site-health?from=" + now.minus(Duration.ofDays(91)) + "&to=" + now, viewer).expectStatus().isBadRequest();
		get("/admin/v1/site-health?from=" + now + "&to=" + now.minusSeconds(60), viewer).expectStatus().isBadRequest();
	}

	@Test
	void domainTrendAndLatestReports() {
		String host = domain();
		Instant now = Instant.now();
		for (int i = 0; i < 22; i++) {
			failure(host, "u" + i, SiteFailure.Kind.RENDER_CRASH, Device.Platform.WINDOWS, "3.1.0", now.minus(Duration.ofMinutes(i)));
		}
		failure(host, "old", SiteFailure.Kind.RENDER_CRASH, Device.Platform.WINDOWS, "3.0.0", now.minus(Duration.ofDays(3)));
		String body = get("/admin/v1/site-health/" + host, signedIn(StaffRole.FINANCE)).expectStatus().isOk().expectBody(String.class)
			.returnResult().getResponseBody();
		assertThat((Integer) JsonPath.read(body, "$.summary.count")).isEqualTo(23);
		assertThat((List<?>) JsonPath.read(body, "$.latest")).hasSize(20);
		assertThat((String) JsonPath.read(body, "$.latest[0].appVersion")).isEqualTo("3.1.0");
		assertThat((List<?>) JsonPath.read(body, "$.trend")).hasSizeGreaterThanOrEqualTo(2);
		assertThat(body).doesNotContain("userId").doesNotContain("deviceId");
	}

	@Test
	void siteSupportUpsertAuditAndAppList() {
		String host = domain();
		Signed support = signedIn(StaffRole.SUPPORT);
		Map<String, Object> body = new HashMap<>();
		body.put("domain", host);
		body.put("status", "KNOWN_ISSUES");
		body.put("unsupportedTextPatterns", List.of("Browser not supported"));
		body.put("reason", "Reports since their update");
		String created = put("/admin/v1/site-support", support, body).expectStatus().isOk().expectBody(String.class).returnResult()
			.getResponseBody();
		String id = JsonPath.read(created, "$.id");
		assertThat((String) JsonPath.read(created, "$.loginSync")).isEqualTo("OFF");
		body.put("status", "SUPPORTED");
		body.put("loginSync", "BETA");
		put("/admin/v1/site-support", support, body).expectStatus().isOk().expectBody()
			.jsonPath("$.id").isEqualTo(id)
			.jsonPath("$.status").isEqualTo("SUPPORTED");
		assertThat(this.mongo.find(Query.query(Criteria.where("targetId").is(id).and("action").is("site-support.update")), AuditEvent.class)
			.collectList().block()).hasSize(2);

		Map<String, Object> both = new HashMap<>(body);
		both.put("type", "WHATSAPP");
		put("/admin/v1/site-support", support, both).expectStatus().isBadRequest();
		Map<String, Object> tooMany = new HashMap<>(body);
		tooMany.put("unsupportedTextPatterns", java.util.Collections.nCopies(21, "x"));
		put("/admin/v1/site-support", support, tooMany).expectStatus().isBadRequest();
		put("/admin/v1/site-support", signedIn(StaffRole.FINANCE), body).expectStatus().isForbidden();

		failure(host, "u1", SiteFailure.Kind.BLANK_PAGE, Device.Platform.ANDROID, "3.1.0", Instant.now());
		get("/admin/v1/site-health/" + host, support).expectStatus().isOk().expectBody()
			.jsonPath("$.summary.supportStatus").isEqualTo("SUPPORTED");

		AppUser user = appUser(randomEmail());
		String etag = this.client.get().uri("/v1/site-support").headers(h -> h.setBearerAuth(user.access())).exchange()
			.expectStatus().isOk()
			.expectBody().jsonPath("$.items[?(@.domain == '" + host + "')].status").isEqualTo(List.of("SUPPORTED"))
			.returnResult().getResponseHeaders().getETag();
		assertThat(etag).startsWith("W/\"");
		this.client.get().uri("/v1/site-support").headers(h -> {
			h.setBearerAuth(user.access());
			h.set(HttpHeaders.IF_NONE_MATCH, etag);
		}).exchange().expectStatus().isNotModified();
		body.put("note", "changed");
		put("/admin/v1/site-support", support, body).expectStatus().isOk();
		this.client.get().uri("/v1/site-support").headers(h -> {
			h.setBearerAuth(user.access());
			h.set(HttpHeaders.IF_NONE_MATCH, etag);
		}).exchange().expectStatus().isOk();
		this.client.get().uri("/v1/site-support").exchange().expectStatus().isUnauthorized();
	}

}
