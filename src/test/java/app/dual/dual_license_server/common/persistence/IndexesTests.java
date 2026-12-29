package app.dual.dual_license_server.common.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;

import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;

import app.dual.dual_license_server.TestcontainersConfiguration;

/** Every index the documents declare is created at startup with the right options. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class IndexesTests {

	@Autowired
	ReactiveMongoTemplate mongo;

	@Test
	void uniqueIndexes() {
		assertIndex("identities", "provider_subject_unique", true, null);
		assertIndex("devices", "userId_installId_unique", true, null);
		assertIndex("refresh_tokens", "tokenHash_unique", true, null);
		assertIndex("user_activity_days", "userId_day_unique", true, null);
		assertIndex("product_events", "userId_type_day_unique", true, null);
		assertIndex("product_events", "type_day", false, null);
		assertIndex("business_members", "businessId_userId_unique", true, null);
		assertIndex("business_members", "userId_unique", true, null);
		assertIndex("business_invites", "businessId_emailHash_unique", true, null);
		assertIndex("business_invites", "tokenHash_unique", true, null);
		assertIndex("workspaces", "businessId", false, null);
		assertIndex("workspace_members", "workspaceId_userId_unique", true, null);
		assertIndex("workspace_members", "userId", false, null);
	}

	@Test
	void lookupIndexes() {
		assertIndex("identities", "userId", false, null);
		assertIndex("refresh_tokens", "familyId", false, null);
		assertIndex("apple_revocations", "createdAt", false, null);
		assertIndex("linked_accounts", "userId_updatedAt", false, null);
		assertIndex("linked_accounts", "workspaceId_updatedAt", false, null);
		assertIndex("linked_account_devices", "linkedAccountId_deviceId_unique", true, null);
		assertIndex("linked_account_devices", "deviceId", false, null);
		assertIndex("audit_events", "businessId_createdAt", false, null);
		assertIndex("audit_events", "businessId_actorUserId_createdAt", false, null);
		assertIndex("staff", "email_unique", true, null);
		assertIndex("staff_sessions", "refreshTokenHash_unique", true, null);
		assertIndex("staff_sessions", "staffId", false, null);
		assertIndex("site_failures", "domain_receivedAt", false, null);
		assertIndex("notes", "targetType_targetId_createdAt", false, null);
		assertIndex("site_support", "type_unique", true, null);
		assertIndex("site_support", "domain_unique", true, null);
	}

	@Test
	void ttlIndexes() {
		for (String collection : List.of("refresh_tokens", "otp_codes", "pending_sign_ins", "rate_limits",
				"sign_up_tokens", "staff_sessions", "staff_pending_sign_ins", "console_totp_pending")) {
			assertIndex(collection, "expiresAt_ttl", false, 0L);
		}
		assertIndex("user_activity_days", "firstSeenAt_ttl", false, 400L * 24 * 60 * 60);
		assertIndex("product_events", "createdAt_ttl", false, 400L * 24 * 60 * 60);
		assertIndex("linked_accounts", "deletedAt_ttl", false, 90L * 24 * 60 * 60);
		assertIndex("site_failures", "receivedAt_ttl", false, 180L * 24 * 60 * 60);
		assertIndex("business_invites", "expiresAt_ttl", false, 30L * 24 * 60 * 60);
	}

	@Test
	void usersEmailIsUniqueOnlyWhenPresent() {
		Document index = index("users", "email_unique_when_present");
		assertThat(index.getBoolean("unique", false)).isTrue();
		assertThat(index.get("partialFilterExpression", Document.class))
			.isEqualTo(Document.parse("{ 'email': { '$type': 2 } }"));
	}

	private void assertIndex(String collection, String name, boolean unique, Long expireAfterSeconds) {
		Document index = index(collection, name);
		assertThat(index.getBoolean("unique", false)).as(collection + "." + name + " unique").isEqualTo(unique);
		Number ttl = index.get("expireAfterSeconds", Number.class);
		if (expireAfterSeconds == null) {
			assertThat(ttl).as(collection + "." + name + " ttl").isNull();
		}
		else {
			assertThat(ttl).as(collection + "." + name + " ttl").isNotNull();
			assertThat(ttl.longValue()).isEqualTo(expireAfterSeconds);
		}
	}

	/** Index creation runs at startup; wait briefly for it rather than assume it has finished. */
	private Document index(String collection, String name) {
		Flux<Document> indexes = this.mongo.getCollection(collection).flatMapMany(c -> c.listIndexes());
		Document[] found = new Document[1];
		StepVerifier.create(indexes.filter(i -> name.equals(i.getString("name")))
			.next()
			.repeatWhenEmpty(10, attempts -> attempts.delayElements(Duration.ofMillis(200))))
			.assertNext(index -> found[0] = index)
			.verifyComplete();
		return found[0];
	}

}
