package app.dual.dual_license_server.admin;

import static app.dual.dual_license_server.billing.BillingTestSupport.periodEnd;
import static app.dual.dual_license_server.billing.BillingTestSupport.priceId;
import static app.dual.dual_license_server.billing.BillingTestSupport.until;
import static org.assertj.core.api.Assertions.assertThat;

import java.text.ParseException;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.jayway.jsonpath.JsonPath;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;

import app.dual.dual_license_server.billing.BillingPeriod;
import app.dual.dual_license_server.billing.Subscription;
import app.dual.dual_license_server.billing.Subscription.OwnerType;
import app.dual.dual_license_server.billing.Subscription.Status;
import app.dual.dual_license_server.business.AuditEvent;
import app.dual.dual_license_server.business.Business;
import app.dual.dual_license_server.common.Ids;

/** Complimentary plans granted by the staff OWNER, their hourly job, and the license dates they give. */
class ComplimentaryTests extends BillingTestBase {

	Signed owner;

	@BeforeEach
	void signInOwner() {
		this.owner = signedIn(StaffRole.OWNER);
	}

	static String userUri(AppUser user) {
		return "/admin/v1/users/" + user.userId() + "/complimentary-subscription";
	}

	static String businessUri(String businessId) {
		return "/admin/v1/businesses/" + businessId + "/complimentary-subscription";
	}

	static Map<String, Object> grant(String planCode, String mode, Map<String, Object> extra) {
		Map<String, Object> body = new HashMap<>(reason());
		body.put("planCode", planCode);
		body.put("mode", mode);
		body.putAll(extra);
		return body;
	}

	void granted(AppUser user, String planCode, String mode, Map<String, Object> extra) {
		post(userUri(user), this.owner, grant(planCode, mode, extra)).expectStatus().isOk()
			.expectBody().jsonPath("$.complimentarySubscription.planCode").isEqualTo(planCode)
			.jsonPath("$.complimentarySubscription.mode").isEqualTo(mode);
	}

	Subscription compOf(AppUser user) {
		return subscription("comp:user:" + user.userId());
	}

	Business business(String id) {
		return this.mongo.findById(id, Business.class).block();
	}

	long audited(String action, String targetId) {
		return this.mongo.count(Query.query(Criteria.where("action").is(action).and("targetId").is(targetId)), AuditEvent.class).block();
	}

	JWTClaimsSet license(AppUser user) {
		String body = body(post("/v1/licenses", user, Map.of()));
		try {
			return SignedJWT.parse(JsonPath.read(body, "$.license")).getJWTClaimsSet();
		}
		catch (ParseException ex) {
			throw new IllegalStateException(ex);
		}
	}

	static void expires(JWTClaimsSet license, Instant exp) throws ParseException {
		assertThat(license.getExpirationTime().toInstant()).isEqualTo(exp);
		assertThat(license.getLongClaim("grace")).isEqualTo(exp.plus(Duration.ofDays(7)).getEpochSecond());
	}

	@Test
	void aFixedGrantNeedsAFutureEnd() {
		AppUser user = personal();
		post(userUri(user), this.owner, grant("personal_plus", "FIXED", Map.of())).expectStatus().isBadRequest();
		post(userUri(user), this.owner, grant("personal_plus", "FIXED", Map.of("expiresAt", inDays(-1).toString()))).expectStatus()
			.isBadRequest();
		assertThat(compOf(user)).isNull();

		Instant end = inDays(45);
		granted(user, "personal_plus", "FIXED", Map.of("expiresAt", end.toString()));
		assertThat(compOf(user).currentPeriodEnd()).isEqualTo(end);
		assertThat(planOf(user)).isEqualTo("personal_plus");
		assertThat(audited("user.complimentary-grant", user.userId())).isEqualTo(1);
		emailed(user.email(), "complimentary-granted", 1);
	}

	@Test
	void recurringRunsMonthlyOrYearlyAndLifetimeNeverEnds() {
		AppUser user = personal();
		granted(user, "personal_plus", "RECURRING", Map.of());
		Subscription monthly = compOf(user);
		assertThat(monthly.period()).isEqualTo(BillingPeriod.MONTHLY);
		assertThat(Duration.between(monthly.updatedAt(), monthly.currentPeriodEnd())).isEqualTo(Duration.ofDays(30));

		// Granting again replaces the one there is.
		granted(user, "personal_pro", "RECURRING", Map.of("period", "YEARLY"));
		Subscription yearly = compOf(user);
		assertThat(yearly.id()).isEqualTo(monthly.id());
		assertThat(Duration.between(yearly.updatedAt(), yearly.currentPeriodEnd())).isEqualTo(Duration.ofDays(365));
		assertThat(planOf(user)).isEqualTo("personal_pro");

		granted(user, "personal_plus", "LIFETIME", Map.of());
		assertThat(compOf(user).lifetime()).isTrue();
		assertThat(compOf(user).currentPeriodEnd()).isNull();
		assertThat(planOf(user)).isEqualTo("personal_plus");
		assertThat(this.mongo.count(Query.query(Criteria.where("ownerId").is(user.userId())), Subscription.class).block()).isEqualTo(1);
		emailed(user.email(), "complimentary-granted", 3);
	}

	@Test
	void revokingFallsBackToAPaidPlanElseFree() {
		AppUser paying = personal();
		subscribed(paying, "personal_plus");
		granted(paying, "personal_pro", "LIFETIME", Map.of());
		assertThat(planOf(paying)).isEqualTo("personal_pro");
		delete(userUri(paying), this.owner, reason()).expectStatus().isOk()
			.expectBody().jsonPath("$.complimentarySubscription").isEmpty();
		assertThat(planOf(paying)).isEqualTo("personal_plus");
		assertThat(audited("user.complimentary-revoke", paying.userId())).isEqualTo(1);

		AppUser other = personal();
		granted(other, "personal_pro", "LIFETIME", Map.of());
		delete(userUri(other), this.owner, reason()).expectStatus().isOk();
		assertThat(planOf(other)).isEqualTo(FREE);
		problem(delete(userUri(other), this.owner, reason()), 404, "no-subscription");
	}

	@Test
	void onlyTheOwnerRoleMayGrantOrRevoke() {
		AppUser user = personal();
		String businessId = user(businessOwner()).businessId();
		for (StaffRole role : List.of(StaffRole.SUPPORT, StaffRole.FINANCE, StaffRole.VIEWER)) {
			Signed other = signedIn(role);
			problem(post(userUri(user), other, grant("personal_plus", "LIFETIME", Map.of())), 403, "admin-role-required");
			problem(delete(userUri(user), other, reason()), 403, "admin-role-required");
			problem(post(businessUri(businessId), other, grant("business_plus", "LIFETIME", Map.of())), 403, "admin-role-required");
			problem(delete(businessUri(businessId), other, reason()), 403, "admin-role-required");
		}
		assertThat(planOf(user)).isEqualTo(FREE);
	}

	@Test
	void theWrongEditionAFreePlanAndABusinessMemberAreRefused() {
		AppUser user = personal();
		for (String code : List.of("business_plus", "personal_free", "personal_nope")) {
			post(userUri(user), this.owner, grant(code, "LIFETIME", Map.of())).expectStatus().isBadRequest();
		}
		AppUser member = businessOwner();
		problem(post(userUri(member), this.owner, grant("personal_plus", "LIFETIME", Map.of())), 403, "personal-only");
		String businessId = user(member).businessId();
		for (String code : List.of("personal_plus", "business_free", "business_nope")) {
			post(businessUri(businessId), this.owner, grant(code, "LIFETIME", Map.of())).expectStatus().isBadRequest();
		}
	}

	@Test
	void aBusinessGrantReachesItsMembersAndRevokingFallsBack() {
		AppUser member = businessOwner();
		String businessId = user(member).businessId();
		post(businessUri(businessId), this.owner, grant("business_plus", "LIFETIME", Map.of("seats", 0))).expectStatus().isBadRequest();
		post(businessUri(businessId), this.owner, grant("business_plus", "LIFETIME", Map.of("seats", 12))).expectStatus().isOk()
			.expectBody().jsonPath("$.complimentarySubscription.mode").isEqualTo("LIFETIME").jsonPath("$.planCode").isEqualTo("business_plus");
		assertThat(business(businessId).seats()).isEqualTo(12);
		assertThat(planOf(member)).isEqualTo("business_plus");
		emailed(member.email(), "complimentary-granted", 1);

		delete(businessUri(businessId), this.owner, reason()).expectStatus().isOk();
		assertThat(business(businessId).planCode()).isEqualTo("business-free");
		assertThat(planOf(member)).isEqualTo("business-free");

		// With a paid subscription underneath, revoking goes back to it.
		this.mongo.insert(Subscription.builder().id(Ids.newId()).ownerType(OwnerType.BUSINESS).ownerId(businessId)
			.source(Subscription.Source.RAZORPAY).externalId("sub_" + Ids.newId()).planCode("business_plus").period(BillingPeriod.MONTHLY)
			.seats(7).status(Status.ACTIVE).currentPeriodEnd(inDays(30)).createdAt(CLOCK.instant()).build()).block();
		post(businessUri(businessId), this.owner, grant("business_pro", "RECURRING", Map.of("period", "YEARLY"))).expectStatus().isOk();
		assertThat(planOf(member)).isEqualTo("business_pro");
		delete(businessUri(businessId), this.owner, reason()).expectStatus().isOk();
		assertThat(business(businessId).planCode()).isEqualTo("business_plus");
		assertThat(business(businessId).seats()).isEqualTo(7);
		assertThat(planOf(member)).isEqualTo("business_plus");
	}

	@Test
	void theEndOfAPaidSubscriptionLeavesABusinessGrantAlone() {
		AppUser member = businessOwner();
		String businessId = user(member).businessId();
		String paid = "sub_" + Ids.newId();
		this.mongo.insert(Subscription.builder().id(Ids.newId()).ownerType(OwnerType.BUSINESS).ownerId(businessId)
			.source(Subscription.Source.RAZORPAY).externalId(paid).planCode("business_plus").period(BillingPeriod.MONTHLY)
			.seats(5).status(Status.ACTIVE).currentPeriodEnd(inDays(-1)).createdAt(CLOCK.instant()).build()).block();
		post(businessUri(businessId), this.owner, grant("business_pro", "LIFETIME", Map.of())).expectStatus().isOk();
		event("subscription.cancelled", paid, until(inDays(-1)));
		assertThat(business(businessId).planCode()).isEqualTo("business_pro");
		assertThat(planOf(member)).isEqualTo("business_pro");
		notEmailed(member.email(), "back-to-free");
	}

	@Test
	void aHaltedPaymentLeavesABusinessOnItsGrant() {
		AppUser member = businessOwner();
		String businessId = user(member).businessId();
		String paid = "sub_" + Ids.newId();
		this.mongo.insert(Subscription.builder().id(Ids.newId()).ownerType(OwnerType.BUSINESS).ownerId(businessId)
			.source(Subscription.Source.RAZORPAY).externalId(paid).planCode("business_plus").period(BillingPeriod.MONTHLY)
			.seats(5).status(Status.ACTIVE).currentPeriodEnd(inDays(30)).createdAt(CLOCK.instant()).build()).block();
		post(businessUri(businessId), this.owner, grant("business_pro", "LIFETIME", Map.of("seats", 12))).expectStatus().isOk();
		event("subscription.pending", paid, Map.of());
		assertThat(business(businessId).status()).isEqualTo(Business.Status.GRACE);
		event("subscription.halted", paid, Map.of());
		assertThat(subscription(paid).status()).isEqualTo(Status.HALTED);
		assertThat(business(businessId).status()).isEqualTo(Business.Status.ACTIVE);
		assertThat(business(businessId).planCode()).isEqualTo("business_pro");
		assertThat(business(businessId).seats()).isEqualTo(12);
		assertThat(planOf(member)).isEqualTo("business_pro");
	}

	/** A Business's ACTIVE {@code business_plus} from Razorpay; returns its external id. */
	String paidPlus(String businessId, int seats) {
		String paid = "sub_" + Ids.newId();
		this.mongo.insert(Subscription.builder().id(Ids.newId()).ownerType(OwnerType.BUSINESS).ownerId(businessId)
			.source(Subscription.Source.RAZORPAY).externalId(paid).planCode("business_plus")
			.razorpayPlanId(priceId("business_plus", "IN", BillingPeriod.MONTHLY)).period(BillingPeriod.MONTHLY)
			.seats(seats).status(Status.ACTIVE).currentPeriodEnd(inDays(30)).createdAt(CLOCK.instant()).build()).block();
		return paid;
	}

	@Test
	void aPaymentNeverLowersABusinessBelowItsGrant() {
		AppUser member = businessOwner();
		String businessId = user(member).businessId();
		String paid = paidPlus(businessId, 5);
		post(businessUri(businessId), this.owner, grant("business_pro", "LIFETIME", Map.of("seats", 12))).expectStatus().isOk();
		event("subscription.halted", paid, Map.of());
		event("subscription.charged", paid, until(inDays(30)));
		assertThat(subscription(paid).status()).isEqualTo(Status.ACTIVE);
		event("subscription.updated", paid,
				Map.of("plan_id", priceId("business_plus", "IN", BillingPeriod.MONTHLY), "quantity", 7));
		assertThat(subscription(paid).seats()).isEqualTo(7);
		assertThat(business(businessId).status()).isEqualTo(Business.Status.ACTIVE);
		assertThat(business(businessId).planCode()).isEqualTo("business_pro");
		assertThat(business(businessId).seats()).isEqualTo(12);
		assertThat(planOf(member)).isEqualTo("business_pro");

		// The same plan from both: the seats paid for count, even when the grant ends later.
		post(businessUri(businessId), this.owner,
				grant("business_plus", "FIXED", Map.of("seats", 5, "expiresAt", inDays(90).toString()))).expectStatus().isOk();
		event("subscription.updated", paid,
				Map.of("plan_id", priceId("business_plus", "IN", BillingPeriod.MONTHLY), "quantity", 10));
		assertThat(business(businessId).planCode()).isEqualTo("business_plus");
		assertThat(business(businessId).seats()).isEqualTo(10);
	}

	@Test
	void theHaltedEmailIsSentOnlyWhenNoOtherPlanIsHeld() {
		AppUser holder = businessOwner();
		String granted = user(holder).businessId();
		String paid = paidPlus(granted, 5);
		post(businessUri(granted), this.owner, grant("business_pro", "LIFETIME", Map.of())).expectStatus().isOk();
		event("subscription.halted", paid, Map.of());

		AppUser other = businessOwner();
		String restricted = user(other).businessId();
		event("subscription.halted", paidPlus(restricted, 5), Map.of());
		assertThat(business(restricted).status()).isEqualTo(Business.Status.RESTRICTED);
		emailed(other.email(), "payment-failed", 1);
		notEmailed(holder.email(), "payment-failed");
	}

	@Test
	void theHourlyJobEndsFixedAndAdvancesRecurring() {
		AppUser fixed = personal();
		AppUser monthly = personal();
		AppUser yearly = personal();
		AppUser lifetime = personal();
		granted(fixed, "personal_plus", "FIXED", Map.of("expiresAt", inDays(5).toString()));
		granted(monthly, "personal_plus", "RECURRING", Map.of("period", "MONTHLY"));
		granted(yearly, "personal_plus", "RECURRING", Map.of("period", "YEARLY"));
		granted(lifetime, "personal_plus", "LIFETIME", Map.of());
		runJob();
		assertThat(planOf(fixed)).isEqualTo("personal_plus");

		periodEnd(this.mongo, "comp:user:" + fixed.userId(), inDays(-1));
		Instant missedTwo = inDays(-35);
		periodEnd(this.mongo, "comp:user:" + monthly.userId(), missedTwo);
		Instant yesterday = inDays(-1);
		periodEnd(this.mongo, "comp:user:" + yearly.userId(), yesterday);
		runJob();
		assertThat(compOf(fixed).status()).isEqualTo(Status.EXPIRED);
		assertThat(planOf(fixed)).isEqualTo(FREE);
		assertThat(compOf(monthly).currentPeriodEnd()).isEqualTo(missedTwo.plus(Duration.ofDays(60)));
		assertThat(compOf(yearly).currentPeriodEnd()).isEqualTo(yesterday.plus(Duration.ofDays(365)));
		for (AppUser kept : List.of(monthly, yearly, lifetime)) {
			assertThat(compOf(kept).status()).isEqualTo(Status.ACTIVE);
			assertThat(planOf(kept)).isEqualTo("personal_plus");
		}
	}

	void runJob() {
		this.subscriptions.expireComplimentarySubscriptions().then(this.subscriptions.renewRecurringComplimentarySubscriptions()).block();
	}

	@Test
	void licenseDatesFollowTheSubscription() throws ParseException {
		AppUser user = personal();
		JWTClaimsSet free = license(user);
		expires(free, free.getIssueTime().toInstant().plus(Duration.ofDays(7)));

		Instant end = inDays(45);
		granted(user, "personal_plus", "FIXED", Map.of("expiresAt", end.toString()));
		expires(license(user), end);

		granted(user, "personal_plus", "LIFETIME", Map.of());
		JWTClaimsSet lifetime = license(user);
		expires(lifetime, lifetime.getIssueTime().toInstant().plus(Duration.ofDays(365)));

		AppUser paying = personal();
		String id = subscribed(paying, "personal_plus");
		expires(license(paying), subscription(id).currentPeriodEnd());
	}

}
