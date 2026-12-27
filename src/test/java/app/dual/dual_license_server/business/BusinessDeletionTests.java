package app.dual.dual_license_server.business;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

/** Business deletion seen from the Business side: the Owner's request and how a DELETED Business is refused. */
class BusinessDeletionTests extends BusinessTestBase {

	String businessId(Session member) {
		return this.members.findByUserId(member.userId()).block().businessId();
	}

	@Test
	void theOwnerRequestsDeletionOnce() {
		Session owner = ownerOf("business-pro", 10);
		String businessId = businessId(owner);
		get("/v1/business", owner).expectStatus().isOk().expectBody().jsonPath("$.deletionRequestedAt").doesNotExist();
		post("/v1/business/deletion-request", owner, Map.of("reason", "x", "code", "123456")).expectStatus().isBadRequest();
		post("/v1/business/deletion-request", owner, Map.of("reason", "We are closing the company")).expectStatus().isBadRequest();
		post("/v1/business/deletion-request/code", owner, Map.of()).expectStatus().isAccepted();
		String code = sender().businessDeletionCode(owner.email());
		post("/v1/business/deletion-request", owner, Map.of("reason", "We are closing the company", "code", code)).expectStatus()
			.isNoContent();
		get("/v1/business", owner).expectStatus().isOk().expectBody().jsonPath("$.deletionRequestedAt").isNotEmpty();
		Business stored = this.mongo.findById(businessId, Business.class).block();
		assertThat(stored.deletionRequestReason()).isEqualTo("We are closing the company");
		assertThat(stored.status()).isEqualTo(Business.Status.ACTIVE);
		assertThat(this.mongo.find(Query.query(Criteria.where("businessId").is(businessId).and("action").is("business.deletion-request")),
				AuditEvent.class).collectList().block()).singleElement()
			.satisfies(event -> assertThat(event.reason()).isEqualTo("We are closing the company"));
		post("/v1/business/deletion-request", owner, Map.of("reason", "Asking again please", "code", code)).expectStatus().isEqualTo(409)
			.expectBody().jsonPath("$.type").isEqualTo("/problems/deletion-already-requested");
		// app.mail.support-email is empty in tests: nothing goes to support, and the request still worked.
		assertThat(sender().deletionRequests()).noneMatch(sent -> sent.endsWith(businessId));
	}

	@Test
	void onlyTheOwnerMayRequestDeletion() {
		Session owner = ownerOf("business-pro", 10);
		for (Session other : java.util.List.of(member(owner, "ADMIN"), billing(owner))) {
			post("/v1/business/deletion-request/code", other, Map.of()).expectStatus().isForbidden();
			post("/v1/business/deletion-request", other, Map.of("reason", "We are closing the company", "code", "123456")).expectStatus()
				.isForbidden();
		}
		assertThat(this.mongo.findById(businessId(owner), Business.class).block().deletionRequestedAt()).isNull();
	}

	@Test
	void aMembershipLeftInADeletedBusinessIsRefused() {
		Session owner = ownerOf("business-pro", 10);
		// As after a delete that stopped part-way: the membership still points to a DELETED Business.
		this.mongo.updateFirst(Query.query(Criteria.where("_id").is(businessId(owner))),
				Update.update("status", Business.Status.DELETED), Business.class).block();
		get("/v1/business", owner).expectStatus().isForbidden().expectBody()
			.jsonPath("$.type").isEqualTo("/problems/business-deleted");
		start(owner.email(), "SIGN_IN", "CONSOLE").expectStatus().isForbidden().expectBody()
			.jsonPath("$.type").isEqualTo("/problems/business-deleted");
	}

}
