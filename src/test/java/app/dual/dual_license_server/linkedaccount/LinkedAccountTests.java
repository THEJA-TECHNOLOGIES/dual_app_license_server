package app.dual.dual_license_server.linkedaccount;

import static app.dual.dual_license_server.auth.AuthTestSupport.device;
import static app.dual.dual_license_server.auth.AuthTestSupport.googleToken;
import static app.dual.dual_license_server.auth.AuthTestSupport.randomEmail;
import static app.dual.dual_license_server.auth.AuthTestSupport.randomIp;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.context.annotation.Import;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.TestcontainersConfiguration;
import app.dual.dual_license_server.auth.AuthTestSupport;
import app.dual.dual_license_server.auth.IdTokenDecoders;
import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.user.UserRepository;

/** /v1/linked-accounts against the real database: sync, versions, tombstones, plan limits, encryption. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = { "app.trust-proxy=true",
		"app.auth.google.client-ids=test-client.apps.googleusercontent.com", "app.auth.apple.audiences=app.dual.test" })
@AutoConfigureWebTestClient
@Import(TestcontainersConfiguration.class)
class LinkedAccountTests {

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
	LinkedAccountRepository accounts;

	@Autowired
	ReactiveMongoTemplate mongo;

	record Session(String userId, String access) {
	}

	Session signIn(String sub, String email, String installId, String intent) {
		String body = this.client.post().uri("/v1/auth/oauth/google").header("X-Forwarded-For", randomIp())
			.bodyValue(Map.of("idToken", googleToken(sub, email, true), "device", device(installId), "intent", intent))
			.exchange().expectStatus().isOk().expectBody(String.class).returnResult().getResponseBody();
		return new Session(JsonPath.read(body, "$.user.id"), JsonPath.read(body, "$.accessToken"));
	}

	Session signUp(String planCode) {
		Session s = signIn("g-" + Ids.newId(), randomEmail(), "install-a", "SIGN_UP");
		if (!"free".equals(planCode)) {
			setPlan(s.userId(), planCode);
		}
		return s;
	}

	void setPlan(String userId, String planCode) {
		this.users.save(this.users.findById(userId).block().withPlanCode(planCode)).block();
	}

	static Map<String, Object> item(String label, long version) {
		Map<String, Object> body = new HashMap<>();
		body.put("label", label);
		body.put("type", "WHATSAPP");
		body.put("identifier", "+919876543210");
		body.put("color", "#25D366");
		body.put("order", 0);
		body.put("version", version);
		return body;
	}

	static String newId() {
		return UUID.randomUUID().toString();
	}

	WebTestClient.ResponseSpec put(Session s, String id, Map<String, Object> body) {
		return this.client.put().uri("/v1/linked-accounts/{id}", id).headers(h -> h.setBearerAuth(s.access()))
			.bodyValue(body).exchange();
	}

	WebTestClient.ResponseSpec delete(Session s, String id) {
		return this.client.delete().uri("/v1/linked-accounts/{id}", id).headers(h -> h.setBearerAuth(s.access())).exchange();
	}

	String list(Session s, String query) {
		return this.client.get().uri("/v1/linked-accounts" + query).headers(h -> h.setBearerAuth(s.access())).exchange()
			.expectStatus().isOk().expectBody(String.class).returnResult().getResponseBody();
	}

	@Test
	void createListAndUpdateWithAHigherVersion() {
		Session s = signUp("free");
		String id = newId();
		put(s, id, item("  Work WhatsApp  ", 1)).expectStatus().isOk().expectBody()
			.jsonPath("$.id").isEqualTo(id)
			.jsonPath("$.label").isEqualTo("Work WhatsApp")
			.jsonPath("$.identifier").isEqualTo("+919876543210")
			.jsonPath("$.version").isEqualTo(1)
			.jsonPath("$.deletedAt").isEmpty();

		String body = list(s, "");
		assertThat((Boolean) JsonPath.read(body, "$.full")).isTrue();
		assertThat((String) JsonPath.read(body, "$.serverTime")).isNotBlank();
		assertThat((List<String>) JsonPath.read(body, "$.items[*].id")).containsExactly(id);

		Map<String, Object> update = item("Personal WhatsApp", 2);
		update.put("color", "#000000");
		put(s, id, update).expectStatus().isOk().expectBody()
			.jsonPath("$.label").isEqualTo("Personal WhatsApp")
			.jsonPath("$.color").isEqualTo("#000000")
			.jsonPath("$.version").isEqualTo(2);
	}

	@Test
	void staleVersionReturnsTheStoredCopyUnchanged() {
		Session s = signUp("free");
		String id = newId();
		put(s, id, item("Work", 5)).expectStatus().isOk();
		for (long stale : List.of(5L, 4L)) {
			put(s, id, item("Old name", stale)).expectStatus().isOk().expectBody()
				.jsonPath("$.label").isEqualTo("Work")
				.jsonPath("$.version").isEqualTo(5);
		}
	}

	@Test
	void deleteWinsAndSinceSyncIncludesTombstones() {
		Session s = signUp("free");
		String id = newId();
		String kept = newId();
		put(s, id, item("Work", 1)).expectStatus().isOk();
		put(s, kept, item("Home", 1)).expectStatus().isOk();
		String since = JsonPath.read(list(s, ""), "$.serverTime");

		delete(s, id).expectStatus().isNoContent();
		delete(s, id).expectStatus().isNoContent();

		put(s, id, item("Back again", 9)).expectStatus().isOk().expectBody()
			.jsonPath("$.id").isEqualTo(id)
			.jsonPath("$.version").isEqualTo(2)
			.jsonPath("$.deletedAt").isNotEmpty()
			.jsonPath("$.label").isEmpty();

		String changes = list(s, "?since=" + since);
		assertThat((Boolean) JsonPath.read(changes, "$.full")).isFalse();
		assertThat((List<String>) JsonPath.read(changes, "$.items[*].id")).containsExactly(id);
		assertThat((Integer) JsonPath.read(changes, "$.items[0].version")).isEqualTo(2);
		assertThat((String) JsonPath.read(changes, "$.items[0].deletedAt")).isNotBlank();

		assertThat((List<String>) JsonPath.read(list(s, ""), "$.items[*].id")).containsExactly(kept);
	}

	@Test
	void sinceOlderThanNinetyDaysReturnsTheFullLiveList() {
		Session s = signUp("free");
		String id = newId();
		put(s, id, item("Work", 1)).expectStatus().isOk();
		delete(s, newIdPut(s)).expectStatus().isNoContent();
		String old = Instant.now().minus(91, ChronoUnit.DAYS).toString();
		String body = list(s, "?since=" + old);
		assertThat((Boolean) JsonPath.read(body, "$.full")).isTrue();
		assertThat((List<String>) JsonPath.read(body, "$.items[*].id")).containsExactly(id);
	}

	String newIdPut(Session s) {
		String id = newId();
		Map<String, Object> body = item("Second", 1);
		body.put("order", 1);
		put(s, id, body).expectStatus().isOk();
		return id;
	}

	@Test
	void freeAllowsTwoAndAnswers409WithTheLimit() {
		Session s = signUp("free");
		put(s, newId(), item("One", 1)).expectStatus().isOk();
		put(s, newId(), item("Two", 1)).expectStatus().isOk();
		put(s, newId(), item("Three", 1)).expectStatus().isEqualTo(409).expectBody()
			.jsonPath("$.type").isEqualTo("/problems/plan-limit")
			.jsonPath("$.limit").isEqualTo(2);
	}

	@Test
	void deletedItemsDoNotCountTowardTheLimit() {
		Session s = signUp("free");
		String one = newId();
		put(s, one, item("One", 1)).expectStatus().isOk();
		put(s, newId(), item("Two", 1)).expectStatus().isOk();
		delete(s, one).expectStatus().isNoContent();
		put(s, newId(), item("Three", 1)).expectStatus().isOk();
	}

	@Test
	void plusAllowsFourAndProHasNoLimit() {
		Session plus = signUp("plus");
		for (int i = 0; i < 4; i++) {
			put(plus, newId(), item("Plus " + i, 1)).expectStatus().isOk();
		}
		put(plus, newId(), item("Plus 5", 1)).expectStatus().isEqualTo(409).expectBody().jsonPath("$.limit").isEqualTo(4);

		Session pro = signUp("pro");
		for (int i = 0; i < 6; i++) {
			put(pro, newId(), item("Pro " + i, 1)).expectStatus().isOk();
		}
	}

	@Test
	void afterADowngradeExistingItemsCanStillBeUpdated() {
		Session s = signUp("plus");
		String id = newId();
		put(s, id, item("One", 1)).expectStatus().isOk();
		for (int i = 0; i < 3; i++) {
			put(s, newId(), item("More " + i, 1)).expectStatus().isOk();
		}
		setPlan(s.userId(), "free");
		put(s, id, item("Renamed", 2)).expectStatus().isOk().expectBody().jsonPath("$.label").isEqualTo("Renamed");
		put(s, newId(), item("New", 1)).expectStatus().isEqualTo(409);
		assertThat((List<?>) JsonPath.read(list(s, ""), "$.items")).hasSize(4);
	}

	@Test
	void anotherUsersItemIs404AndNeverListed() {
		Session owner = signUp("free");
		Session other = signUp("free");
		String id = newId();
		put(owner, id, item("Mine", 1)).expectStatus().isOk();

		put(other, id, item("Theirs", 2)).expectStatus().isNotFound().expectBody()
			.jsonPath("$.type").isEqualTo("/problems/linked-account-not-found");
		delete(other, id).expectStatus().isNotFound();
		delete(other, newId()).expectStatus().isNotFound();
		assertThat((List<?>) JsonPath.read(list(other, ""), "$.items")).isEmpty();
		assertThat((List<?>) JsonPath.read(list(other, "?since=" + Instant.now().minus(1, ChronoUnit.DAYS)), "$.items")).isEmpty();
		put(owner, id, item("Mine", 1)).expectStatus().isOk().expectBody().jsonPath("$.label").isEqualTo("Mine");
	}

	@Test
	void fieldRulesAreValidated() {
		Session s = signUp("free");
		Map<String, Object> custom = item("Mail", 1);
		custom.put("type", "CUSTOM");
		put(s, newId(), custom).expectStatus().isBadRequest().expectBody()
			.jsonPath("$.errors[0].field").isEqualTo("domain");

		Map<String, Object> whatsappWithDomain = item("Work", 1);
		whatsappWithDomain.put("domain", "web.whatsapp.com");
		put(s, newId(), whatsappWithDomain).expectStatus().isBadRequest().expectBody()
			.jsonPath("$.errors[0].field").isEqualTo("domain");

		Map<String, Object> badColor = item("Work", 1);
		badColor.put("color", "green");
		put(s, newId(), badColor).expectStatus().isBadRequest().expectBody()
			.jsonPath("$.errors[0].field").isEqualTo("color");

		Map<String, Object> badDomain = item("Mail", 1);
		badDomain.put("type", "CUSTOM");
		badDomain.put("domain", "https://Mail.example.com/inbox");
		put(s, newId(), badDomain).expectStatus().isBadRequest().expectBody()
			.jsonPath("$.errors[0].field").isEqualTo("domain");

		put(s, newId(), item("   ", 1)).expectStatus().isBadRequest().expectBody()
			.jsonPath("$.errors[0].field").isEqualTo("label");
		put(s, "not-a-uuid", item("Work", 1)).expectStatus().isBadRequest().expectBody()
			.jsonPath("$.errors[0].field").isEqualTo("id");

		custom.put("domain", "mail.example.com");
		put(s, newId(), custom).expectStatus().isOk().expectBody().jsonPath("$.domain").isEqualTo("mail.example.com");
	}

	@Test
	void identifierIsStoredEncryptedAndReturnedDecrypted() {
		Session s = signUp("free");
		String id = newId();
		put(s, id, item("Work", 1)).expectStatus().isOk().expectBody().jsonPath("$.identifier").isEqualTo("+919876543210");

		Document raw = this.mongo.getCollection("linked_accounts").flatMap(c -> Mono.from(c.find(new Document("_id", id)).first())).block();
		assertThat(raw.toJson()).doesNotContain("9876543210");
		assertThat(raw.getString("identifierEnc")).startsWith("v1:");
		assertThat((String) JsonPath.read(list(s, ""), "$.items[0].identifier")).isEqualTo("+919876543210");
	}

	@Test
	void reorderRaisesVersionsOnlyOfMovedItemsSoAnotherDeviceSeesThem() {
		String sub = "g-" + Ids.newId();
		String email = randomEmail();
		Session a = signIn(sub, email, "install-a", "SIGN_UP");
		setPlan(a.userId(), "plus");
		String first = newId();
		String second = newId();
		String still = newId();
		put(a, first, item("First", 1)).expectStatus().isOk();
		Map<String, Object> body = item("Second", 1);
		body.put("order", 1);
		put(a, second, body).expectStatus().isOk();
		body = item("Still", 1);
		body.put("order", 2);
		put(a, still, body).expectStatus().isOk();
		Session b = signIn(sub, email, "install-b", "SIGN_IN");
		String since = JsonPath.read(list(b, ""), "$.serverTime");

		this.client.put().uri("/v1/linked-accounts/order").headers(h -> h.setBearerAuth(a.access()))
			.bodyValue(List.of(Map.of("id", first, "order", 1), Map.of("id", second, "order", 0), Map.of("id", still, "order", 2)))
			.exchange().expectStatus().isNoContent();

		String changes = list(b, "?since=" + since);
		assertThat((List<String>) JsonPath.read(changes, "$.items[*].id")).containsExactlyInAnyOrder(first, second);
		assertThat((List<Integer>) JsonPath.read(changes, "$.items[*].version")).containsOnly(2);
		assertThat(this.accounts.findById(still).block().version()).isEqualTo(1);
		assertThat((List<String>) JsonPath.read(list(b, ""), "$.items[*].id")).containsExactly(second, first, still);
	}

	@Test
	void orderUpdateAndDeleteAll() {
		Session s = signUp("plus");
		String a = newId();
		String b = newId();
		put(s, a, item("A", 1)).expectStatus().isOk();
		Map<String, Object> second = item("B", 1);
		second.put("order", 1);
		put(s, b, second).expectStatus().isOk();
		Instant before = this.accounts.findById(a).block().updatedAt();

		this.client.put().uri("/v1/linked-accounts/order").headers(h -> h.setBearerAuth(s.access()))
			.bodyValue(List.of(Map.of("id", a, "order", 1), Map.of("id", b, "order", 0), Map.of("id", newId(), "order", 2)))
			.exchange().expectStatus().isNoContent();
		assertThat((List<String>) JsonPath.read(list(s, ""), "$.items[*].id")).containsExactly(b, a);
		assertThat(this.accounts.findById(a).block().updatedAt()).isAfterOrEqualTo(before);

		this.client.delete().uri("/v1/linked-accounts").headers(h -> h.setBearerAuth(s.access())).exchange()
			.expectStatus().isNoContent();
		assertThat((List<?>) JsonPath.read(list(s, ""), "$.items")).isEmpty();
		assertThat(this.accounts.findById(a).block()).isNull();
	}

}
