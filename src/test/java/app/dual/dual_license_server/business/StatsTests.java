package app.dual.dual_license_server.business;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.test.context.bean.override.convention.TestBean;

import app.dual.dual_license_server.user.User;
import app.dual.dual_license_server.user.UserActivityDay;

/** {@code GET /v1/business/stats} for a seeded Business. */
class StatsTests extends BusinessTestBase {

	static final MovableClock CLOCK = new MovableClock();

	@TestBean
	Clock clock;

	static Clock clock() {
		return CLOCK;
	}

	String created(String uri, Session s, Object body) {
		return JsonPath.read(post(uri, s, body).expectStatus().isCreated().expectBody(String.class).returnResult().getResponseBody(),
				"$.id");
	}

	@Test
	void businessMembersActivityRowsCarryTheBusiness() throws InterruptedException {
		Session owner = ownerOf("business-plus", 10);
		String businessId = this.mongo.findById(owner.userId(), User.class).block().businessId();
		Query rows = Query.query(Criteria.where("userId").is(owner.userId()));
		long deadline = System.nanoTime() + 5_000_000_000L;
		while (!this.mongo.exists(rows, UserActivityDay.class).block()) {
			assertThat(System.nanoTime()).as("no activity row within 5s").isLessThan(deadline);
			Thread.sleep(50);
		}
		UserActivityDay row = this.mongo.findOne(rows, UserActivityDay.class).block();
		assertThat(row.edition()).isEqualTo(User.Edition.BUSINESS);
		assertThat(row.businessId()).isEqualTo(businessId);
	}

	@Test
	void numbersForASeededBusiness() {
		Session owner = ownerOf("business-plus", 10);
		Session plain = member(owner, null);
		googleSignIn(plain.email(), "install-b");
		consoleSignIn(owner.email());
		invite(owner, List.of("pending@example.com"), null).expectStatus().isOk();
		String bakery = created("/v1/business/workspaces", owner, Map.of("name", "Bakery"));
		String cafe = created("/v1/business/workspaces", owner, Map.of("name", "Cafe"));
		created("/v1/business/workspaces/" + bakery + "/linked-accounts", owner, Map.of("label", "A", "type", "WHATSAPP"));
		created("/v1/business/workspaces/" + bakery + "/linked-accounts", owner, Map.of("label", "B", "type", "WHATSAPP"));
		created("/v1/business/workspaces/" + cafe + "/linked-accounts", owner, Map.of("label", "C", "type", "WHATSAPP"));
		post("/v1/business/workspaces/" + cafe + "/archive", owner, Map.of()).expectStatus().is2xxSuccessful();
		// The plain member was also active 3 days ago.
		LocalDate today = LocalDate.now(UserActivityDay.ACTIVITY_ZONE);
		this.mongo.insert(new UserActivityDay("old-" + plain.userId(), plain.userId(), today.minusDays(3).toString(), null, null,
				Instant.now(), null, null)).block();

		String stats = get("/v1/business/stats", owner).expectStatus().isOk().expectBody(String.class).returnResult()
			.getResponseBody();
		assertThat((Integer) JsonPath.read(stats, "$.seats.used")).isEqualTo(2);
		assertThat((Integer) JsonPath.read(stats, "$.seats.bought")).isEqualTo(10);
		assertThat((Integer) JsonPath.read(stats, "$.seats.pendingInvites")).isEqualTo(1);
		assertThat((Integer) JsonPath.read(stats, "$.workspaces.used")).isEqualTo(1);
		assertThat((Integer) JsonPath.read(stats, "$.linkedAccounts.total")).isEqualTo(3);
		assertThat((Integer) JsonPath.read(stats, "$.linkedAccounts.addedLast30Days")).isEqualTo(3);
		assertThat((Integer) JsonPath.read(stats, "$.activeMembers.today")).isEqualTo(2);
		assertThat((Integer) JsonPath.read(stats, "$.activeMembers.last7Days")).isEqualTo(2);
		assertThat((Integer) JsonPath.read(stats, "$.devicesSignedIn")).isEqualTo(3);
		assertThat((List<?>) JsonPath.read(stats, "$.activePerDay")).hasSize(30);
		assertThat((String) JsonPath.read(stats, "$.activePerDay[29].date")).isEqualTo(today.toString());
		assertThat((Integer) JsonPath.read(stats, "$.activePerDay[29].count")).isEqualTo(2);
		assertThat((Integer) JsonPath.read(stats, "$.activePerDay[26].count")).isEqualTo(1);
		assertThat((Integer) JsonPath.read(stats, "$.activePerDay[0].count")).isEqualTo(0);
		assertThat((List<?>) JsonPath.read(stats, "$.perWorkspace")).hasSize(1);
		assertThat((String) JsonPath.read(stats, "$.perWorkspace[0].workspaceId")).isEqualTo(bakery);
		assertThat((String) JsonPath.read(stats, "$.perWorkspace[0].name")).isEqualTo("Bakery");
		assertThat((Integer) JsonPath.read(stats, "$.perWorkspace[0].linkedAccounts")).isEqualTo(2);
	}

	@Test
	void aSignInAt2000UtcCountsOnTheNextIstDate() throws InterruptedException {
		Session owner = ownerOf("business-pro", 10);
		Session plain = member(owner, null);
		Query rows = Query.query(Criteria.where("userId").in(owner.userId(), plain.userId()));
		// Rows are written after the sign-up answers: wait for both, or a late one lands after the remove.
		for (int i = 0; i < 50 && this.mongo.count(rows, UserActivityDay.class).block() < 2; i++) {
			Thread.sleep(100);
		}
		this.mongo.remove(rows, UserActivityDay.class).block();
		LocalDate utcDate = LocalDate.now(ZoneOffset.UTC);
		CLOCK.fixed = utcDate.atTime(20, 0).toInstant(ZoneOffset.UTC);
		try {
			googleSignIn(plain.email(), "install-b");
			List<UserActivityDay> recorded = List.of();
			for (int i = 0; i < 50 && recorded.isEmpty(); i++) {
				Thread.sleep(100);
				recorded = this.mongo.find(rows, UserActivityDay.class).collectList().block();
			}
			// 20:00 UTC is 01:30 IST the next day.
			assertThat(recorded).extracting(UserActivityDay::day).containsExactly(utcDate.plusDays(1).toString());

			String stats = get("/v1/business/stats", owner).expectStatus().isOk().expectBody(String.class).returnResult()
				.getResponseBody();
			assertThat((Integer) JsonPath.read(stats, "$.activeMembers.today")).isEqualTo(1);
			assertThat((String) JsonPath.read(stats, "$.activePerDay[29].date")).isEqualTo(utcDate.plusDays(1).toString());
			assertThat((Integer) JsonPath.read(stats, "$.activePerDay[29].count")).isEqualTo(1);
			assertThat((Integer) JsonPath.read(stats, "$.activePerDay[28].count")).isEqualTo(0);
		}
		finally {
			CLOCK.fixed = null;
		}
	}

	@Test
	void onlyOwnersAndAdmins() {
		Session owner = ownerOf("business-pro", 10);
		get("/v1/business/stats", member(owner, "ADMIN")).expectStatus().isOk().expectBody()
			.jsonPath("$.workspaces.limit").isNumber()
			.jsonPath("$.perWorkspace[0].limit").doesNotExist();
		get("/v1/business/stats", member(owner, null)).expectStatus().isForbidden();
		get("/v1/business/stats", billing(owner)).expectStatus().isForbidden();
	}

	/** The system UTC clock, or a fixed instant while {@code fixed} is set. */
	static final class MovableClock extends Clock {

		volatile Instant fixed;

		@Override
		public ZoneId getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(ZoneId zone) {
			throw new UnsupportedOperationException();
		}

		@Override
		public Instant instant() {
			Instant at = this.fixed;
			return (at != null) ? at : Instant.now();
		}

	}

}
