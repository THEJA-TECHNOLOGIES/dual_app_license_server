package app.dual.dual_license_server.admin;

import static app.dual.dual_license_server.auth.AuthTestSupport.randomEmail;
import static app.dual.dual_license_server.auth.AuthTestSupport.randomIp;
import static app.dual.dual_license_server.billing.BillingTestSupport.RAZORPAY;
import static app.dual.dual_license_server.billing.BillingTestSupport.payment;
import static app.dual.dual_license_server.billing.BillingTestSupport.razorpay;
import static app.dual.dual_license_server.billing.BillingTestSupport.until;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

import app.dual.dual_license_server.billing.BillingPeriod;
import app.dual.dual_license_server.billing.Payment;
import app.dual.dual_license_server.billing.Refund;
import app.dual.dual_license_server.billing.Subscription;
import app.dual.dual_license_server.business.AuditEvent;
import app.dual.dual_license_server.business.Business;
import app.dual.dual_license_server.business.BusinessInvite;
import app.dual.dual_license_server.business.BusinessMember;
import app.dual.dual_license_server.business.BusinessRole;
import app.dual.dual_license_server.common.Hashes;
import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.linkedaccount.LinkedAccount;
import app.dual.dual_license_server.user.User;

/** Resetting test accounts: only what belongs to testda...@theja.in addresses goes. */
@TestPropertySource(properties = "app.test-accounts.enabled=true")
class TestAccountResetTests extends BillingTestBase {

	private static final String RESET = "/admin/v1/test-accounts/reset";

	static String testEmail() {
		return "testda-" + Ids.newId() + "@theja.in";
	}

	/** Every stored document as JSON, by collection and id. */
	Map<String, String> everything() {
		Map<String, String> all = new HashMap<>();
		for (String name : this.mongo.getCollectionNames().collectList().block()) {
			this.mongo.findAll(Document.class, name).toIterable().forEach(d -> all.put(name + "/" + d.get("_id"), d.toJson()));
		}
		return all;
	}

	String onboard(String ownerEmail) {
		Map<String, Object> body = Map.of("name", "Acme " + Ids.newId(), "ownerEmail", ownerEmail, "ownerName", "Owner Name",
				"ownerUsesSeat", true);
		String id = JsonPath.read(body(this.client.post().uri("/dev/businesses").bodyValue(body).exchange()), "$.businessId");
		// As if it had paid: every Business starts on the free plan.
		this.businessService.applyPlan(this.mongo.findById(id, Business.class).block(), "business-pro", 5).block();
		return id;
	}

	void invite(AppUser owner, String... emails) {
		post("/v1/business/invites", owner, Map.of("emails", List.of(emails))).expectStatus().is2xxSuccessful();
	}

	/** A workspace linked account added by {@code addedBy}. */
	String linkedAccount(String businessId, AppUser addedBy) {
		String id = Ids.newId();
		this.mongo.insert(new LinkedAccount(id, null, "Shop", LinkedAccount.Type.WHATSAPP, null, null, null, 0, 1, Instant.now(),
				Instant.now(), null, businessId, "workspace-" + businessId, addedBy.userId(), "h-" + id)).block();
		return id;
	}

	/** An ACTIVE Razorpay subscription with one charge (its webhook stored) and a refund; returns the ids of all four. */
	Set<String> paid(Subscription.OwnerType type, String ownerId) {
		String externalId = "sub_" + Ids.newId();
		String subscriptionId = Ids.newId();
		this.mongo.insert(Subscription.builder().id(subscriptionId).ownerType(type).ownerId(ownerId)
			.source(Subscription.Source.RAZORPAY).externalId(externalId)
			.planCode((type == Subscription.OwnerType.USER) ? "personal_plus" : "business_plus").razorpayPlanId("plan_x")
			.period(BillingPeriod.MONTHLY).region("IN").seats(5).status(Subscription.Status.ACTIVE).currentPeriodEnd(inDays(30))
			.createdAt(CLOCK.instant()).updatedAt(CLOCK.instant()).build()).block();
		String razorpayPaymentId = "pay_" + Ids.newId();
		String event = razorpay(this.client, "subscription.charged", externalId, until(inDays(30)),
				payment(razorpayPaymentId, externalId, "captured", 5000));
		String paymentId = this.mongo.findOne(Query.query(Criteria.where("razorpayPaymentId").is(razorpayPaymentId)), Payment.class)
			.block().id();
		this.mongo.insert(Refund.builder().id("refund-" + paymentId).paymentId(paymentId).razorpayRefundId("rfnd_" + Ids.newId())
			.amount(100).currency("INR").status(Refund.Status.PROCESSED).createdAt(CLOCK.instant()).build()).block();
		return Set.of("subscriptions/" + subscriptionId, "payments/" + paymentId, "refunds/refund-" + paymentId, "billing_events/" + event);
	}

	Staff testStaff(StaffRole role) {
		Staff member = insertStaff(role, Staff.Status.ACTIVE);
		return this.mongo.findAndModify(Query.query(Criteria.where("_id").is(member.id())), Update.update("email", testEmail()),
				org.springframework.data.mongodb.core.FindAndModifyOptions.options().returnNew(true), Staff.class).block();
	}

	@Test
	void deletesTestAccountsAndNothingElse() {
		// What a real customer has: a Personal user who pays, and a Business that pays, with a test member and invites.
		AppUser normal = personal();
		Set<String> normalMoney = new HashSet<>(paid(Subscription.OwnerType.USER, normal.userId()));
		AppUser owner = businessOwner();
		String businessId = user(owner).businessId();
		normalMoney.addAll(paid(Subscription.OwnerType.BUSINESS, businessId));
		String memberEmail = testEmail();
		String invitedTest = testEmail();
		String invitedNormal = randomEmail();
		invite(owner, memberEmail, invitedTest, invitedNormal);
		AppUser testMember = appUser(memberEmail, sender().lastInviteToken(memberEmail));
		String ownersAccount = linkedAccount(businessId, owner);
		String testersAccount = linkedAccount(businessId, testMember);
		Signed normalStaff = signedIn(StaffRole.SUPPORT);

		// Test accounts: a paying Personal user, a paying Business with a normal member, one whose Owner never joined, staff.
		AppUser testUser = appUser(testEmail());
		Set<String> testMoney = new HashSet<>(paid(Subscription.OwnerType.USER, testUser.userId()));
		AppUser testOwner = appUser(testEmailOnboarded());
		String testBusinessId = user(testOwner).businessId();
		testMoney.addAll(paid(Subscription.OwnerType.BUSINESS, testBusinessId));
		String joinedEmail = randomEmail();
		invite(testOwner, joinedEmail, randomEmail());
		AppUser joined = appUser(joinedEmail, sender().lastInviteToken(joinedEmail));
		linkedAccount(testBusinessId, joined);
		String unclaimedBusinessId = onboard(testEmail());
		Signed otherStaff = signIn(testStaff(StaffRole.VIEWER));
		Signed caller = signIn(testStaff(StaffRole.OWNER));
		this.client.post().uri("/v1/auth/email/start").header("X-Forwarded-For", randomIp())
			.bodyValue(Map.of("email", testUser.email(), "intent", "SIGN_IN")).exchange().expectStatus().isAccepted();
		String codeKey = Hashes.sha256(testUser.email());
		RAZORPAY.reset();
		RAZORPAY.fail("POST", testMoneySubscription(testBusinessId) + "/cancel", 400, "Already cancelled");

		Map<String, String> before = everything();
		assertThat(before).containsKeys("otp_codes/" + codeKey).containsKeys(testMoney.toArray(String[]::new));
		post(RESET, caller, stepUp(nextCode(caller.secret()))).expectStatus().isOk().expectBody()
			.jsonPath("$.users").isEqualTo(3)
			.jsonPath("$.businesses").isEqualTo(2)
			.jsonPath("$.staff").isEqualTo(1)
			.jsonPath("$.members").isEqualTo(3)
			.jsonPath("$.devices").isEqualTo(3)
			.jsonPath("$.linkedAccounts").isEqualTo(2)
			.jsonPath("$.subscriptionsCancelled").isEqualTo(1)
			.jsonPath("$.subscriptionCancelsFailed").isEqualTo(1)
			.jsonPath("$.subscriptions").isEqualTo(2)
			.jsonPath("$.payments").isEqualTo(2)
			.jsonPath("$.refunds").isEqualTo(2)
			.jsonPath("$.billingEvents").isEqualTo(2);
		Map<String, String> after = everything();

		// Gone: no document names a test user, Business or staff member, except the audit log of what staff did,
		// the tombstone in the real Business, and the activity days of the test Business's normal member.
		for (String id : List.of(testUser.userId(), testOwner.userId(), testMember.userId(), testBusinessId, unclaimedBusinessId,
				otherStaff.staffId())) {
			assertThat(after.entrySet().stream().filter(e -> e.getValue().contains(id)).map(Map.Entry::getKey))
				.as(id).allMatch(key -> key.startsWith("audit_events/") || key.equals("linked_accounts/" + testersAccount)
						|| (key.startsWith("user_activity_days/") && after.get(key).contains(joined.userId())));
		}
		assertThat(after).doesNotContainKeys(testMoney.toArray(String[]::new)).doesNotContainKey("otp_codes/" + codeKey);
		assertThat(after.keySet()).noneMatch(key -> key.startsWith("rate_limits/code-email:" + codeKey));
		assertThat(RAZORPAY.requests("POST", "/cancel")).hasSize(2)
			.allSatisfy(request -> assertThat(request.json().path("cancel_at_cycle_end").asInt()).isZero());

		// Nothing else: every removed or changed document names something of a test account, or the test Business's member.
		List<String> allowed = List.of(testUser.userId(), testOwner.userId(), testMember.userId(), testBusinessId, unclaimedBusinessId,
				otherStaff.staffId(), caller.staffId(), joined.userId(), testersAccount);
		Set<String> testInvites = Set.of(Hashes.sha256(memberEmail), Hashes.sha256(invitedTest));
		assertThat(before.entrySet().stream().filter(e -> !e.getValue().equals(after.get(e.getKey()))))
			.allSatisfy(e -> assertThat(allowed.stream().anyMatch(e.getValue()::contains)
					|| testInvites.stream().anyMatch(e.getValue()::contains) || testMoney.contains(e.getKey())
					|| e.getKey().startsWith("otp_codes/") || e.getKey().startsWith("rate_limits/")).as(e.toString()).isTrue());

		// The real customer still works, with the test member's seat free and their account dropped from other devices.
		assertThat(after).containsKeys(normalMoney.toArray(String[]::new));
		get("/v1/me", normal).expectStatus().isOk();
		get("/v1/business", owner).expectStatus().isOk();
		get("/admin/v1/search?q=ab", normalStaff).expectStatus().isOk();
		Query ofBusiness = Query.query(Criteria.where("businessId").is(businessId));
		assertThat(this.mongo.find(ofBusiness, BusinessMember.class).collectList().block()).singleElement()
			.satisfies(member -> assertThat(member.businessRole()).isEqualTo(BusinessRole.OWNER));
		assertThat(this.mongo.find(ofBusiness, BusinessInvite.class).map(BusinessInvite::emailHash).collectList().block())
			.contains(Hashes.sha256(invitedNormal)).doesNotContainAnyElementsOf(testInvites);
		assertThat(this.mongo.findById(businessId, Business.class).block().status()).isEqualTo(Business.Status.ACTIVE);
		assertThat(this.mongo.findById(ownersAccount, LinkedAccount.class).block().deletedAt()).isNull();
		assertThat(this.mongo.findById(testersAccount, LinkedAccount.class).block().deletedAt()).isNotNull();
		// The test Business's normal member keeps their account, as when any Business is deleted.
		assertThat(this.mongo.findById(joined.userId(), User.class).block())
			.satisfies(u -> assertThat(u.email()).isEqualTo(joinedEmail), u -> assertThat(u.status()).isEqualTo(User.Status.DISABLED));

		// The caller stays signed in, the reset is audited, and a test address can start again at once.
		get("/admin/v1/me/security", caller).expectStatus().isOk();
		assertThat(this.mongo.find(Query.query(Criteria.where("action").is("test-accounts.reset").and("actorUserId").is(caller.staffId())),
				AuditEvent.class).collectList().block()).singleElement()
			.satisfies(event -> assertThat(event.details()).containsEntry("users", 3L));
		appUser(testUser.email());
	}

	/** A Business onboarded for a test Owner; returns the Owner's email, to sign up with. */
	private String testEmailOnboarded() {
		String email = testEmail();
		onboard(email);
		return email;
	}

	private String testMoneySubscription(String ownerId) {
		return this.mongo.findOne(Query.query(Criteria.where("ownerId").is(ownerId)), Subscription.class).block().externalId();
	}

	@Test
	void onlyAnOwnerWithAStepUpCodeMayReset() {
		AppUser testUser = appUser(testEmail());
		Signed owner = signedIn(StaffRole.OWNER);
		problem(post(RESET, owner, reason()), 401, "step-up-required");
		problem(post(RESET, owner, stepUp("000000")), 401, "step-up-required");
		post(RESET, owner, Map.of("totpCode", nextCode(owner.secret()))).expectStatus().isBadRequest();
		for (StaffRole role : List.of(StaffRole.SUPPORT, StaffRole.FINANCE, StaffRole.VIEWER)) {
			Signed other = signedIn(role);
			problem(post(RESET, other, stepUp(nextCode(other.secret()))), 403, "admin-role-required");
		}
		this.client.post().uri(RESET).bodyValue(stepUp("000000")).exchange().expectStatus().isUnauthorized();
		assertThat(this.mongo.findById(testUser.userId(), User.class).block()).isNotNull();
	}

	/** 30 sign-in codes an hour for a test address, users and staff alike; 5 for every other. */
	@Test
	void aTestAddressMayAskForMoreSignInCodes() {
		assertSignInCodesPerHour(testEmail(), 30);
		assertSignInCodesPerHour(randomEmail(), 5);
	}

	void assertSignInCodesPerHour(String email, int limit) {
		for (int i = 0; i < limit; i++) {
			startSignUp(email).expectStatus().isAccepted();
			emailStart(email).expectStatus().isAccepted();
		}
		startSignUp(email).expectStatus().isEqualTo(429);
		emailStart(email).expectStatus().isEqualTo(429);
	}

	WebTestClient.ResponseSpec startSignUp(String email) {
		return this.client.post().uri("/v1/auth/email/start").header("X-Forwarded-For", randomIp())
			.bodyValue(Map.of("email", email, "intent", "SIGN_UP")).exchange();
	}

}
