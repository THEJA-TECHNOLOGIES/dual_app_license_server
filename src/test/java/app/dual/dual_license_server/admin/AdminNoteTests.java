package app.dual.dual_license_server.admin;

import static app.dual.dual_license_server.auth.AuthTestSupport.randomEmail;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;

import app.dual.dual_license_server.business.AuditEvent;
import app.dual.dual_license_server.user.User;

/** Internal notes on users and Businesses. */
class AdminNoteTests extends AdminTestBase {

	@Test
	void notesOnAUserByRole() {
		AppUser user = appUser(randomEmail());
		String path = "/admin/v1/users/" + user.userId() + "/notes";
		Signed support = signedIn(StaffRole.SUPPORT);
		Signed finance = signedIn(StaffRole.FINANCE);
		post(path, support, Map.of("text", "  First call.  ")).expectStatus().isCreated().expectBody()
			.jsonPath("$.text").isEqualTo("First call.")
			.jsonPath("$.staffId").isEqualTo(support.staffId())
			.jsonPath("$.targetType").isEqualTo("USER");
		post(path, finance, Map.of("text", "Refund asked.")).expectStatus().isCreated();
		post(path, signedIn(StaffRole.VIEWER), Map.of("text", "Nope")).expectStatus().isForbidden().expectBody()
			.jsonPath("$.type").isEqualTo("/problems/admin-role-required");
		post(path, support, Map.of("text", " ")).expectStatus().isBadRequest();
		post(path, support, Map.of("text", "x".repeat(2001))).expectStatus().isBadRequest();

		String list = get(path, signedIn(StaffRole.VIEWER)).expectStatus().isOk().expectBody(String.class).returnResult()
			.getResponseBody();
		assertThat((List<String>) JsonPath.read(list, "$[*].text")).containsExactly("Refund asked.", "First call.");
		get("/admin/v1/users/unknown/notes", support).expectStatus().isNotFound();
		assertThat(this.mongo.count(Query.query(Criteria.where("targetId").is(user.userId())), AuditEvent.class).block()).isZero();
	}

	@Test
	void notesOnABusiness() {
		AppUser owner = businessOwner();
		String businessId = this.mongo.findById(owner.userId(), User.class).block().businessId();
		String path = "/admin/v1/businesses/" + businessId + "/notes";
		post(path, signedIn(StaffRole.OWNER), Map.of("text", "Pilot until March.")).expectStatus().isCreated().expectBody()
			.jsonPath("$.targetType").isEqualTo("BUSINESS");
		get(path, signedIn(StaffRole.FINANCE)).expectStatus().isOk().expectBody().jsonPath("$.length()").isEqualTo(1);
		post("/admin/v1/businesses/unknown/notes", signedIn(StaffRole.SUPPORT), Map.of("text", "x")).expectStatus().isNotFound()
			.expectBody().jsonPath("$.type").isEqualTo("/problems/business-not-found");
	}

}
