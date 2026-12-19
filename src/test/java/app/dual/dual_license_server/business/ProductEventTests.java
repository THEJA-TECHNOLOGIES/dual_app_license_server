package app.dual.dual_license_server.business;

import static app.dual.dual_license_server.auth.AuthTestSupport.randomEmail;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;

import app.dual.dual_license_server.device.Device.Platform;
import app.dual.dual_license_server.user.ProductEvent;
import app.dual.dual_license_server.user.ProductEvent.Type;
import app.dual.dual_license_server.user.User;

/** product_events: upgrade-viewed reports and limit hits, once per user, type and day. */
class ProductEventTests extends BusinessTestBase {

	List<ProductEvent> events(String userId, Type type) {
		return this.mongo.find(Query.query(Criteria.where("userId").is(userId).and("type").is(type)), ProductEvent.class)
			.collectList()
			.block();
	}

	@Test
	void upgradeViewedIsKeptOncePerDay() {
		Session user = googleSignUp(randomEmail());
		post("/v1/events/upgrade-viewed", user, Map.of("source", "LIMIT_SHEET")).expectStatus().isNoContent();
		post("/v1/events/upgrade-viewed", user, Map.of("source", "PLANS")).expectStatus().isNoContent();
		post("/v1/events/upgrade-viewed", user, Map.of("source", "NOWHERE")).expectStatus().isBadRequest();

		List<ProductEvent> found = events(user.userId(), Type.UPGRADE_VIEWED);
		assertThat(found).hasSize(1);
		ProductEvent event = found.getFirst();
		assertThat(event.source()).isEqualTo("LIMIT_SHEET");
		assertThat(event.platform()).isEqualTo(Platform.ANDROID);
		assertThat(event.edition()).isEqualTo(User.Edition.PERSONAL);
		assertThat(event.day()).matches("\\d{4}-\\d{2}-\\d{2}");
		assertThat(event.createdAt()).isNotNull();
	}

	@Test
	void upgradeViewedAllowsSixtyAnHour() {
		Session user = googleSignUp(randomEmail());
		for (int i = 0; i < 60; i++) {
			post("/v1/events/upgrade-viewed", user, Map.of("source", "SETTINGS")).expectStatus().isNoContent();
		}
		post("/v1/events/upgrade-viewed", user, Map.of("source", "SETTINGS")).expectStatus().isEqualTo(429).expectBody()
			.jsonPath("$.type").isEqualTo("/problems/rate-limited");
	}

	@Test
	void deviceAndPlanLimitHitsAreRecordedOncePerDay() {
		String email = randomEmail();
		Session user = googleSignUp(email);
		google(email, "SIGN_IN", "install-b", null).expectStatus().isEqualTo(409);
		google(email, "SIGN_IN", "install-c", null).expectStatus().isEqualTo(409);
		List<ProductEvent> devices = events(user.userId(), Type.DEVICE_LIMIT_HIT);
		assertThat(devices).hasSize(1);
		assertThat(devices.getFirst().source()).isEqualTo("DEVICES");
		assertThat(devices.getFirst().platform()).isEqualTo(Platform.ANDROID);

		for (int i = 0; i < 4; i++) {
			put("/v1/linked-accounts/" + UUID.randomUUID(), user, Map.of("label", "Item " + i, "type", "WHATSAPP", "identifier",
					"+9198123456" + i, "order", i, "version", 1));
		}
		List<ProductEvent> plan = events(user.userId(), Type.PLAN_LIMIT_HIT);
		assertThat(plan).hasSize(1);
		assertThat(plan.getFirst().source()).isEqualTo("LINKED_ACCOUNTS");

		Session owner = ownerOf("business-free", 0);
		for (String name : List.of("One", "Two")) {
			post("/v1/business/workspaces", owner, Map.of("name", name)).expectStatus().isCreated();
		}
		post("/v1/business/workspaces", owner, Map.of("name", "Three")).expectStatus().isEqualTo(409);
		List<ProductEvent> workspaces = events(owner.userId(), Type.PLAN_LIMIT_HIT);
		assertThat(workspaces).hasSize(1);
		assertThat(workspaces.getFirst().source()).isEqualTo("WORKSPACES");
		assertThat(workspaces.getFirst().edition()).isEqualTo(User.Edition.BUSINESS);
	}

}
