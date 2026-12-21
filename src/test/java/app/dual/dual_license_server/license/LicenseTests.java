package app.dual.dual_license_server.license;

import static app.dual.dual_license_server.auth.AuthTestSupport.device;
import static app.dual.dual_license_server.auth.AuthTestSupport.googleToken;
import static app.dual.dual_license_server.auth.AuthTestSupport.randomEmail;
import static app.dual.dual_license_server.auth.AuthTestSupport.randomIp;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

import com.jayway.jsonpath.JsonPath;
import com.nimbusds.jose.crypto.ECDSAVerifier;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.context.annotation.Import;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.test.StepVerifier;

import app.dual.dual_license_server.TestcontainersConfiguration;
import app.dual.dual_license_server.auth.AuthTestSupport;
import app.dual.dual_license_server.auth.IdTokenDecoders;
import app.dual.dual_license_server.billing.BillingPeriod;
import app.dual.dual_license_server.billing.Subscription;
import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.common.security.JwtProperties;
import app.dual.dual_license_server.user.UserRepository;

/** POST /v1/licenses and the JWKS, against the real signing key and database. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = { "app.trust-proxy=true",
		"app.auth.google.client-ids=test-client.apps.googleusercontent.com", "app.auth.apple.audiences=app.dual.test" })
@AutoConfigureWebTestClient
@Import(TestcontainersConfiguration.class)
class LicenseTests {

	@TestBean
	IdTokenDecoders idTokenDecoders;

	static IdTokenDecoders idTokenDecoders() {
		return AuthTestSupport.decoders();
	}

	@Autowired
	WebTestClient client;

	@Autowired
	UserRepository users;

	@Autowired
	LicenseRepository licenses;

	@Autowired
	JwtProperties jwt;

	@Autowired
	ReactiveMongoTemplate mongo;

	record Session(String userId, String deviceId, String access) {
	}

	Session signIn(String sub, String email, String installId, String intent) {
		String body = this.client.post().uri("/v1/auth/oauth/google").header("X-Forwarded-For", randomIp())
			.bodyValue(Map.of("idToken", googleToken(sub, email, true), "device", device(installId), "intent", intent))
			.exchange().expectStatus().isOk().expectBody(String.class).returnResult().getResponseBody();
		return new Session(JsonPath.read(body, "$.user.id"), JsonPath.read(body, "$.device.id"), JsonPath.read(body, "$.accessToken"));
	}

	Session signUp() {
		return signIn("g-" + Ids.newId(), randomEmail(), "install-a", "SIGN_UP");
	}

	void setPlan(String userId, String planCode) {
		this.users.save(this.users.findById(userId).block().withPlanCode(planCode)).block();
	}

	WebTestClient.ResponseSpec issue(String access) {
		return this.client.post().uri("/v1/licenses").headers(h -> h.setBearerAuth(access)).exchange();
	}

	String issueBody(String access) {
		return issue(access).expectStatus().isOk().expectBody(String.class).returnResult().getResponseBody();
	}

	ECKey jwksKey() throws Exception {
		String body = this.client.get().uri("/.well-known/jwks.json").exchange()
			.expectStatus().isOk().expectBody(String.class).returnResult().getResponseBody();
		return JWKSet.parse(body).getKeys().get(0).toECKey();
	}

	@Test
	void freeLicenseHasTheRightHeaderClaimsTimesAndSignature() throws Exception {
		Session s = signUp();
		String body = issueBody(s.access());
		SignedJWT license = SignedJWT.parse(JsonPath.read(body, "$.license"));
		JWTClaimsSet claims = license.getJWTClaimsSet();
		ECKey key = jwksKey();

		assertThat(license.getHeader().getType().getType()).isEqualTo("license+jwt");
		assertThat(license.getHeader().getKeyID()).isEqualTo(key.getKeyID());
		assertThat(license.verify(new ECDSAVerifier(key))).isTrue();

		assertThat(claims.getIssuer()).isEqualTo(this.jwt.issuer());
		assertThat(claims.getSubject()).isEqualTo(s.userId());
		assertThat(claims.getStringClaim("did")).isEqualTo(s.deviceId());
		assertThat(claims.getStringClaim("ed")).isEqualTo("PERSONAL");
		assertThat(claims.getStringClaim("plan")).isEqualTo("free");
		assertThat(claims.getJSONObjectClaim("lim")).isEqualTo(
				Map.of("linkedAccounts", 2L, "devices", 1L, "desktop", true, "sync", true, "loginSync", false));
		assertThat(claims.getJWTID()).isNotBlank();

		Instant iat = claims.getIssueTime().toInstant();
		Instant exp = claims.getExpirationTime().toInstant();
		long grace = claims.getLongClaim("grace");
		assertThat(Duration.between(iat, exp)).isEqualTo(Duration.ofDays(7));
		assertThat(grace).isEqualTo(exp.plus(Duration.ofDays(7)).getEpochSecond());

		assertThat((String) JsonPath.read(body, "$.plan")).isEqualTo("free");
		assertThat((Integer) JsonPath.read(body, "$.limits.linkedAccounts")).isEqualTo(2);
		assertThat(Instant.parse(JsonPath.read(body, "$.expiresAt"))).isEqualTo(exp);
		assertThat(Instant.parse(JsonPath.read(body, "$.graceUntil")).getEpochSecond()).isEqualTo(grace);
		assertThat(Instant.parse(JsonPath.read(body, "$.serverTime"))).isEqualTo(iat);
	}

	@Test
	void plusLicenseUsesThePlanFromTheDatabase() throws Exception {
		Session s = signUp();
		setPlan(s.userId(), "plus");
		// The access token still says free; the license must not.
		String body = issueBody(s.access());
		JWTClaimsSet claims = SignedJWT.parse(JsonPath.read(body, "$.license")).getJWTClaimsSet();
		assertThat(claims.getStringClaim("plan")).isEqualTo("plus");
		assertThat(claims.getJSONObjectClaim("lim")).isEqualTo(
				Map.of("linkedAccounts", 4L, "devices", -1L, "desktop", true, "sync", true, "loginSync", true));
		assertThat((Integer) JsonPath.read(body, "$.limits.devices")).isEqualTo(-1);
	}

	@Test
	void activeSubscriptionLicenseUsesPeriodEndPlusSevenDaysGrace() throws Exception {
		Session s = signUp();
		setPlan(s.userId(), "plus");
		Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
		Instant periodEnd = now.plus(Duration.ofDays(30));
		Subscription sub = Subscription.builder()
			.id(Ids.newId())
			.ownerType(Subscription.OwnerType.USER)
			.ownerId(s.userId())
			.source(Subscription.Source.RAZORPAY)
			.externalId("sub_" + Ids.newId())
			.planCode("plus")
			.period(BillingPeriod.MONTHLY)
			.region("IN")
			.seats(1)
			.status(Subscription.Status.ACTIVE)
			.currentPeriodEnd(periodEnd)
			.cancelAtPeriodEnd(false)
			.createdAt(now)
			.updatedAt(now)
			.build();
		StepVerifier.create(this.mongo.insert(sub)).expectNextCount(1).verifyComplete();

		String body = issueBody(s.access());
		JWTClaimsSet claims = SignedJWT.parse(JsonPath.read(body, "$.license")).getJWTClaimsSet();
		Instant exp = claims.getExpirationTime().toInstant();
		long grace = claims.getLongClaim("grace");

		assertThat(exp).isEqualTo(periodEnd);
		assertThat(grace).isEqualTo(periodEnd.plus(Duration.ofDays(7)).getEpochSecond());
		assertThat(Instant.parse(JsonPath.read(body, "$.expiresAt"))).isEqualTo(periodEnd);
		assertThat(Instant.parse(JsonPath.read(body, "$.graceUntil")).getEpochSecond()).isEqualTo(grace);
	}

	@Test
	void eachDeviceGetsItsOwnDeviceId() throws Exception {
		String sub = "g-" + Ids.newId();
		String email = randomEmail();
		Session a = signIn(sub, email, "install-a", "SIGN_UP");
		setPlan(a.userId(), "plus");
		Session b = signIn(sub, email, "install-b", "SIGN_IN");

		String didA = SignedJWT.parse(JsonPath.read(issueBody(a.access()), "$.license")).getJWTClaimsSet().getStringClaim("did");
		String didB = SignedJWT.parse(JsonPath.read(issueBody(b.access()), "$.license")).getJWTClaimsSet().getStringClaim("did");
		assertThat(didA).isEqualTo(a.deviceId()).isNotEqualTo(b.deviceId());
		assertThat(didB).isEqualTo(b.deviceId());
	}

	@Test
	void licenseIsNotAnAccessToken() {
		Session s = signUp();
		String license = JsonPath.read(issueBody(s.access()), "$.license");
		this.client.get().uri("/v1/me").headers(h -> h.setBearerAuth(license)).exchange().expectStatus().isUnauthorized();
		issue(license).expectStatus().isUnauthorized();
	}

	@Test
	void licenseIsSavedWithItsFields() throws Exception {
		Session s = signUp();
		JWTClaimsSet claims = SignedJWT.parse(JsonPath.read(issueBody(s.access()), "$.license")).getJWTClaimsSet();
		StepVerifier.create(this.licenses.findById(claims.getJWTID()))
			.assertNext(saved -> {
				assertThat(saved.userId()).isEqualTo(s.userId());
				assertThat(saved.deviceId()).isEqualTo(s.deviceId());
				assertThat(saved.planCode()).isEqualTo("free");
				assertThat(saved.issuedAt()).isEqualTo(claims.getIssueTime().toInstant());
				assertThat(saved.expiresAt()).isEqualTo(claims.getExpirationTime().toInstant());
				assertThat(saved.revokedAt()).isNull();
			})
			.verifyComplete();
	}

	@Test
	void sixtyFirstLicenseInAnHourIs429() {
		Session s = signUp();
		for (int i = 0; i < 60; i++) {
			issue(s.access()).expectStatus().isOk();
		}
		issue(s.access()).expectStatus().isEqualTo(429)
			.expectHeader().exists(HttpHeaders.RETRY_AFTER)
			.expectBody().jsonPath("$.type").isEqualTo("/problems/rate-limited");
	}

	@Test
	void jwksIsPublicCacheableAndHasNoPrivatePart() {
		String body = this.client.get().uri("/.well-known/jwks.json").exchange()
			.expectStatus().isOk()
			.expectHeader().value(HttpHeaders.CACHE_CONTROL, value -> assertThat(value).contains("public").contains("max-age=3600"))
			.expectBody(String.class).returnResult().getResponseBody();
		List<Map<String, Object>> keys = JsonPath.read(body, "$.keys");
		assertThat(keys).hasSize(1);
		assertThat(keys.get(0)).containsEntry("kty", "EC").containsKey("kid").doesNotContainKey("d");
	}

}
