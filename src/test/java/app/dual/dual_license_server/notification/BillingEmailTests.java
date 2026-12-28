package app.dual.dual_license_server.notification;

import static app.dual.dual_license_server.billing.BillingTestSupport.eventually;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.billing.BillingPeriod;
import app.dual.dual_license_server.billing.Payment;
import app.dual.dual_license_server.billing.Plan;
import app.dual.dual_license_server.billing.PlanCatalog;
import app.dual.dual_license_server.billing.PlanPrice;
import app.dual.dual_license_server.billing.Subscription;
import app.dual.dual_license_server.billing.Subscription.OwnerType;
import app.dual.dual_license_server.billing.Subscription.Source;
import app.dual.dual_license_server.billing.event.BillingEmailEvent;
import app.dual.dual_license_server.billing.event.BillingEmailEvent.Kind;
import app.dual.dual_license_server.business.Business;
import app.dual.dual_license_server.business.BusinessService;
import app.dual.dual_license_server.common.PlanProperties;
import app.dual.dual_license_server.linkedaccount.LinkedAccount;
import app.dual.dual_license_server.notification.SmtpEmailSenderTests.CapturingMailSender;
import app.dual.dual_license_server.user.User;
import app.dual.dual_license_server.user.UserService;

/** Every billing email from its event to the rendered template, with the database mocked. */
class BillingEmailTests {

	static final Instant END = Instant.parse("2027-01-18T05:00:00Z");

	final CapturingMailSender mail = new CapturingMailSender();

	final ReactiveMongoTemplate mongo = mock(ReactiveMongoTemplate.class);

	final UserService users = mock(UserService.class);

	final BusinessService businesses = mock(BusinessService.class);

	final PlanCatalog plans = new PlanCatalog(new PlanProperties(Map.of()), this.mongo, Clock.systemUTC());

	final EmailNotificationListener listener = new EmailNotificationListener(
			new SmtpEmailSender(this.mail, SmtpEmailSenderTests.PROPERTIES, "", Clock.systemUTC(), SmtpEmailSenderTests.TEST_ACCOUNTS), this.users, null, null, null, this.plans,
			Clock.systemUTC(), SmtpEmailSenderTests.PROPERTIES, this.mongo, this.businesses);

	static Plan plan(String code, User.Edition edition, String name, boolean paid, int devices, int accounts, int perWorkspace) {
		return new Plan(code, edition, name, new PlanProperties.Plan(devices, accounts, true, true, false, 0, perWorkspace, 0), paid, null,
				null, true, END, "test");
	}

	static Subscription.SubscriptionBuilder subscription(OwnerType type, Source source, String planCode) {
		return Subscription.builder().id("s1").ownerType(type).ownerId("o1").source(source).planCode(planCode).razorpayPlanId("plan_1")
			.period(BillingPeriod.MONTHLY).seats(3).status(Subscription.Status.ACTIVE).currentPeriodEnd(END).store("PLAY_STORE");
	}

	/** Handles the event for {@code sub} and returns the email's HTML. */
	String html(Subscription sub, Kind kind, String previousPlan, Instant nextChargeAt, boolean halted) throws Exception {
		when(this.mongo.findAll(Plan.class)).thenReturn(Flux.just(
				plan("personal_free", User.Edition.PERSONAL, "Free", false, 1, 2, 0),
				plan("personal_plus", User.Edition.PERSONAL, "Plus", true, -1, 4, 0),
				plan("personal_pro", User.Edition.PERSONAL, "Pro", true, -1, -1, 0),
				plan("business_free", User.Edition.BUSINESS, "Business Free", false, 1, -1, 5),
				plan("business_plus", User.Edition.BUSINESS, "Business Plus", true, -1, -1, 10)));
		this.plans.reload().block();
		when(this.mongo.findById("s1", Subscription.class)).thenReturn(Mono.just(sub));
		when(this.users.findById("o1")).thenReturn(Mono.just(User.builder().id("o1").email("a@example.com").displayName("Ann")
			.status(User.Status.ACTIVE).build()));
		when(this.mongo.findById("o1", Business.class)).thenReturn(Mono.just(Business.builder().id("o1").name("Acme")
			.ownerUserId("u1").status(Business.Status.ACTIVE).build()));
		when(this.businesses.billingRecipient(any())).thenReturn(Mono.just(new BusinessService.BillingRecipient("owner@example.com", "Olive")));
		when(this.mongo.findOne(any(Query.class), eq(PlanPrice.class))).thenReturn(
				Mono.just(new PlanPrice("p1", sub.planCode(), "IN", sub.period(), "INR", 5000, "plan_1", true, END, "test")));
		when(this.mongo.findById("pay1", Payment.class)).thenReturn(Mono.just(Payment.builder().id("pay1").amount(5000).currency("INR")
			.razorpayPaymentId("pay_x").razorpayInvoiceId("inv_x").method("upi").paidAt(END).build()));
		when(this.mongo.count(any(Query.class), eq(LinkedAccount.class))).thenReturn(Mono.just(5L));

		int before = this.mail.sent.size();
		this.listener.onBilling(new BillingEmailEvent(kind, "s1", "pay1", previousPlan, nextChargeAt, halted));
		eventually(() -> this.mail.sent.size() > before);
		String html = SmtpEmailSenderTests.html(this.mail.sent.getLast());
		assertThat(html).doesNotContain("${");
		return html;
	}

	String lastRecipient() throws Exception {
		return this.mail.sent.getLast().getAllRecipients()[0].toString();
	}

	static Subscription personal() {
		return subscription(OwnerType.USER, Source.RAZORPAY, "personal_plus").build();
	}

	@Test
	void activatedChangedAndCancelled() throws Exception {
		assertThat(html(personal(), Kind.PLAN_ACTIVATED, null, null, false)).contains("Plus").contains("₹50.00").contains("18 Jan 2027");
		assertThat(html(personal(), Kind.PLAN_CHANGED, "personal_pro", null, false)).contains("Pro").contains("Plus");
		assertThat(html(personal(), Kind.SUBSCRIPTION_CANCELLED, null, null, false)).contains("18 Jan 2027");
		assertThat(lastRecipient()).isEqualTo("a@example.com");
	}

	@Test
	void theReceiptShowsPeriodAndPaymentMethod() throws Exception {
		assertThat(html(personal(), Kind.PAYMENT_RECEIPT, null, null, false)).contains("Plus, monthly").contains("UPI").contains("inv_x")
			.contains("₹50.00");
		Subscription yearly = subscription(OwnerType.USER, Source.RAZORPAY, "personal_plus").period(BillingPeriod.YEARLY).build();
		assertThat(html(yearly, Kind.PAYMENT_RECEIPT, null, null, false)).contains("Plus, yearly").contains("18 Jan 2026");
	}

	@Test
	void aFailedPaymentSaysWhatHappensNext() throws Exception {
		assertThat(html(personal(), Kind.PAYMENT_FAILED, null, Instant.parse("2026-12-20T05:00:00Z"), false)).contains("20 Dec 2026");
		assertThat(html(personal(), Kind.PAYMENT_FAILED, null, null, false)).contains("next few days");
		// A Business pays per seat, and its Owner gets the mail.
		Subscription business = subscription(OwnerType.BUSINESS, Source.RAZORPAY, "business_plus").build();
		assertThat(html(business, Kind.PAYMENT_FAILED, null, null, true)).contains("is paused").contains("₹150.00");
		assertThat(lastRecipient()).isEqualTo("owner@example.com");
	}

	@Test
	void backToFreeShowsTheFreePlansLimits() throws Exception {
		assertThat(html(personal(), Kind.BACK_TO_FREE, "personal_plus", null, false)).contains("Plus").contains("2 accounts")
			.contains("3 accounts"); // 5 linked accounts: 3 over the free limit
		Subscription business = subscription(OwnerType.BUSINESS, Source.RAZORPAY, "business_plus").build();
		assertThat(html(business, Kind.BACK_TO_FREE, "business_plus", null, false)).contains("5 accounts per workspace");
	}

	@Test
	void storeAndComplimentaryEmails() throws Exception {
		Subscription store = subscription(OwnerType.USER, Source.REVENUECAT, "personal_plus").build();
		assertThat(html(store, Kind.PLAN_ACTIVATED, null, null, false)).contains("Google Play");
		assertThat(html(store, Kind.STORE_BILLING_ISSUE, null, Instant.parse("2026-12-20T05:00:00Z"), false)).contains("Google Play")
			.contains("20 Dec 2026");
		Subscription lifetime = subscription(OwnerType.USER, Source.COMPLIMENTARY, "personal_pro").lifetime(true).currentPeriodEnd(null)
			.build();
		assertThat(html(lifetime, Kind.COMPLIMENTARY_GRANTED, null, null, false)).contains("Never (Lifetime)").contains("Pro");
	}

}
