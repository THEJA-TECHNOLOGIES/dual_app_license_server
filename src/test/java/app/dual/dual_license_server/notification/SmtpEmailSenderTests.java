package app.dual.dual_license_server.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mock.env.MockEnvironment;

import app.dual.dual_license_server.admin.StaffRole;
import app.dual.dual_license_server.business.BusinessRole;
import app.dual.dual_license_server.common.TestAccounts;
import app.dual.dual_license_server.device.Device.Platform;

/** The SMTP sender against a capturing JavaMailSender: subjects, recipients, filled and escaped templates. */
@ExtendWith(OutputCaptureExtension.class)
class SmtpEmailSenderTests {

	/** Keeps messages instead of talking SMTP. */
	static final class CapturingMailSender extends JavaMailSenderImpl {

		final List<MimeMessage> sent = new ArrayList<>();

		@Override
		public void send(MimeMessage... messages) {
			this.sent.addAll(List.of(messages));
		}

	}

	static final MailProperties PROPERTIES = new MailProperties("Dual App <no-reply@example.com>", "https://cdn.example.com/logo.png",
			"https://example.com/support", "https://example.com/privacy", "https://example.com/terms", "https://example.com/open",
			"https://example.com/download", "https://example.com/devices", "https://example.com/pricing", "https://console.example.com",
			"https://site.example.com", "support@example.com");

	static final Instant WHEN = Instant.parse("2026-12-18T05:00:00Z");

	/** On, with the default pattern. */
	static final TestAccounts TEST_ACCOUNTS = new TestAccounts(true, Pattern.compile("(?i)^testda[^@]*@theja\\.in$"));

	final CapturingMailSender mail = new CapturingMailSender();

	final SmtpEmailSender sender = new SmtpEmailSender(this.mail, PROPERTIES, "", Clock.systemUTC(), TEST_ACCOUNTS);

	MimeMessage last() {
		return this.mail.sent.getLast();
	}

	static String html(MimeMessage message) throws IOException, MessagingException {
		return (String) message.getContent();
	}

	void assertRendered(String to, String subject) throws IOException, MessagingException {
		MimeMessage message = last();
		assertThat(message.getSubject()).isEqualTo(subject);
		assertThat(message.getAllRecipients()[0].toString()).isEqualTo(to);
		assertThat(message.getFrom()[0].toString()).contains("no-reply@example.com");
		assertThat(html(message)).doesNotContain("${").contains("https://example.com/privacy");
	}

	@Test
	void testAddressesAreNeverEmailedAndTheirInviteLinksAreLogged(CapturedOutput output) {
		this.sender.sendSignInCode("testda1@theja.in", "482913").block();
		this.sender.sendWelcome("TestDA+x@Theja.in", "Ann").block();
		this.sender.sendStaffStepUpCode("testda@theja.in", "Sam", "482913").block();
		this.sender.sendBackToFree("testda1@theja.in", "Ann", "Plus", 1L, "2 accounts", 1).block();
		this.sender.sendBusinessInvite("testda2@theja.in", "Acme", "Ravi", null, List.of(), "tokMember", WHEN).block();
		this.sender.sendOwnerInvite("testda3@theja.in", "Owner", "Acme", "tokOwner", WHEN).block();
		this.sender.sendStaffInvite("testda4@theja.in", "Sam", StaffRole.SUPPORT, "Priya", "https://site.example.com/admin").block();
		assertThat(this.mail.sent).isEmpty();
		assertThat(output).contains("[TEST-MAIL] skipped sign-in-code testda1@theja.in")
			.contains("[TEST-MAIL] skipped welcome TestDA+x@Theja.in")
			.contains("[INVITE] testda2@theja.in https://site.example.com/invite/?token=tokMember")
			.contains("[INVITE] testda3@theja.in https://console.example.com/invite/tokOwner")
			.contains("[INVITE] testda4@theja.in https://site.example.com/admin");
	}

	/** Without a mail host: every invite link under profile local, else only a test address's. */
	@Test
	void theLoggingSenderLogsInviteLinksOnlyUnderLocalOrForTestAddresses(CapturedOutput output) {
		MockEnvironment local = new MockEnvironment();
		local.setActiveProfiles("local");
		LoggingEmailSender onLocal = new LoggingEmailSender(PROPERTIES, new TestAccounts(false, TEST_ACCOUNTS.emailPattern()), local);
		onLocal.sendBusinessInvite("member@example.com", "Acme", "Ravi", null, List.of(), "tokMember", WHEN).block();
		onLocal.sendBusinessInvite("admin@example.com", "Acme", "Ravi", BusinessRole.ADMIN, List.of(), "tokAdmin", WHEN).block();
		onLocal.sendOwnerInvite("owner@example.com", "Owner", "Acme", "tokOwner", WHEN).block();
		onLocal.sendStaffInvite("staff@theja.in", "Sam", StaffRole.SUPPORT, "Priya", "https://site.example.com/admin").block();
		LoggingEmailSender noProfile = new LoggingEmailSender(PROPERTIES, TEST_ACCOUNTS, new MockEnvironment());
		noProfile.sendOwnerInvite("testda9@theja.in", "Owner", "Acme", "tokTest", WHEN).block();
		noProfile.sendOwnerInvite("hidden@example.com", "Owner", "Acme", "tokHidden", WHEN).block();
		assertThat(output).contains("[INVITE] member@example.com https://site.example.com/invite/?token=tokMember")
			.contains("[INVITE] admin@example.com https://console.example.com/invite/tokAdmin")
			.contains("[INVITE] owner@example.com https://console.example.com/invite/tokOwner")
			.contains("[INVITE] staff@theja.in https://site.example.com/admin")
			.contains("[INVITE] testda9@theja.in https://console.example.com/invite/tokTest")
			.doesNotContain("[INVITE] hidden@example.com");
	}

	@Test
	void everyOtherAddressIsStillEmailed() {
		List<String> normal = List.of("ravi@theja.in", "testda1@gmail.com", "mytestda1@theja.in", "testda1@theja.in.example.com",
				"testda1@thejaxin");
		normal.forEach(email -> this.sender.sendSignInCode(email, "482913").block());
		assertThat(this.mail.sent).hasSize(normal.size());
		// Off (the default, and always under prod): test addresses are emailed like any other.
		new SmtpEmailSender(this.mail, PROPERTIES, "", Clock.systemUTC(), new TestAccounts(false, TEST_ACCOUNTS.emailPattern()))
			.sendSignInCode("testda1@theja.in", "482913").block();
		assertThat(this.mail.sent).hasSize(normal.size() + 1);
	}

	@Test
	void everyTemplateIsFilledAndEscaped() throws Exception {
		this.sender.sendSignInCode("a@example.com", "482913").block();
		assertRendered("a@example.com", "Your Dual App sign-in code: 482913");
		assertThat(html(last())).contains("482913");

		this.sender.sendWelcome("a@example.com", "<b>Ann & Co</b>").block();
		assertRendered("a@example.com", "Welcome to Dual App");
		assertThat(html(last())).contains("&lt;b&gt;Ann &amp; Co&lt;/b&gt;").doesNotContain("<b>Ann");

		this.sender.sendNewDeviceAlert("a@example.com", "Ann", Platform.ANDROID, "Pixel 9", 2, -1, WHEN).block();
		assertRendered("a@example.com", "New sign-in on Pixel 9");
		assertThat(html(last())).contains("Pixel 9").contains("unlimited").contains("18 Dec 2026, 10:30 AM IST");

		this.sender.sendBusinessInvite("m@example.com", "Acme", "Ravi", BusinessRole.ADMIN, List.of("Client A", "Client B"), "tok123",
				WHEN).block();
		assertRendered("m@example.com", "Ravi invited you to Acme on Dual App");
		assertThat(html(last())).contains("https://console.example.com/invite/tok123").contains("Client A, Client B").contains("Admin");

		this.sender.sendOwnerInvite("o@example.com", "Owner", "Acme", "tok456", WHEN).block();
		assertRendered("o@example.com", "Set up Acme on Dual App");
		assertThat(html(last())).contains("https://console.example.com/invite/tok456").doesNotContain("Plan").doesNotContain("Seats");

		this.sender.sendSignedOutForSafety("a@example.com", "Ann", Platform.WINDOWS, null, WHEN).block();
		assertRendered("a@example.com", "We signed you out of Dual App on Windows");

		this.sender.sendAccountDeleted("a@example.com", "Ann", WHEN).block();
		assertRendered("a@example.com", "Your Dual App account is deleted");

		this.sender.sendDeletionRequest("support@example.com", "Acme", "biz-1", "<i>Closing</i>", WHEN).block();
		assertRendered("support@example.com", "Deletion requested: Acme");
		assertThat(html(last())).contains("biz-1").contains("&lt;i&gt;Closing&lt;/i&gt;").contains("18 Dec 2026, 10:30 AM IST");

		this.sender.sendStaffInvite("s@theja.in", "Sam", StaffRole.SUPPORT, "Priya", "https://admin.example.com").block();
		assertRendered("s@theja.in", "You're invited to Theja Admin");
		assertThat(html(last())).contains("https://admin.example.com").contains("Hi Sam,").contains("Priya added you to Theja Admin as <b>Support</b>")
			.contains("Sign in to Theja Admin").contains("authenticator app");

		this.sender.sendStaffStepUpCode("s@theja.in", "Sam", "482913").block();
		assertRendered("s@theja.in", "Your Theja Admin confirmation code: 482913");
		assertThat(html(last())).contains("482913").contains("Hi Sam,").contains("10 minutes");

		this.sender.sendStaffTotpReset("s@theja.in", "Sam", "Priya", WHEN).block();
		assertRendered("s@theja.in", "Your Theja Admin two-step sign-in was reset");
		assertThat(html(last())).contains("Priya reset your two-step sign-in on 18 Dec 2026, 10:30 AM IST").contains("/admin\"");

		this.sender.sendRefundProcessed("a@example.com", "Ann", 5000, "INR", "upi", "rfnd_1", "inv_1", WHEN, "Plus").block();
		assertThat(last().getSubject()).startsWith("Your refund of ").contains("50");
		assertThat(html(last())).doesNotContain("${").contains("rfnd_1").contains("inv_1").contains("Plus");

		this.sender.sendRefundRequest("support@example.com", "Acme", "biz-1", "Ravi (r@example.com)", 5000, "INR", WHEN, "pay_1", null,
				"<i>Twice</i>").block();
		assertRendered("support@example.com", "Refund requested: Acme");
		assertThat(html(last())).contains("biz-1").contains("Ravi (r@example.com)").contains("pay_1").contains("&lt;i&gt;Twice&lt;/i&gt;")
			.doesNotContain("Deletion");
	}

	@Test
	void consoleRolesGetTheConsoleLinkAndOthersTheWebsiteInvitePage() throws Exception {
		for (BusinessRole role : List.of(BusinessRole.OWNER, BusinessRole.ADMIN, BusinessRole.BILLING)) {
			this.sender.sendBusinessInvite("m@example.com", "Acme", "Ravi", role, List.of(), "tok-" + role, WHEN).block();
			assertRendered("m@example.com", "Ravi invited you to Acme on Dual App");
			assertThat(html(last())).contains("href=\"https://console.example.com/invite/tok-" + role + "\"")
				.contains("Open the invite").doesNotContain("Install Dual App").doesNotContain("/invite/?token");
		}
		// A plain member, and a member who only manages a workspace: the app.
		for (List<String> workspaces : List.of(List.<String>of(), List.of("Client A"))) {
			this.sender.sendBusinessInvite("m@example.com", "Acme", "Ravi", null, workspaces, "tok-app", WHEN).block();
			assertRendered("m@example.com", "Ravi invited you to Acme on Dual App");
			assertThat(html(last())).contains("href=\"https://site.example.com/invite/?token=tok-app\"").contains("Get Dual App")
				.contains("Install Dual App").doesNotContain("/invite/tok-app");
		}
	}

	@Test
	void aMissingValueFailsTheSendAndSendsNothing() {
		MailProperties noLogo = new MailProperties("Dual App <no-reply@example.com>", null, "s", "p", "t", "o", "d", "v", "r", "c", "w", "");
		SmtpEmailSender broken = new SmtpEmailSender(this.mail, noLogo, "", Clock.systemUTC(), TEST_ACCOUNTS);
		assertThatThrownBy(() -> broken.sendWelcome("a@example.com", "Ann").block()).isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("welcome")
			.hasMessageContaining("logoUrl")
			.hasMessageNotContaining("Ann");
		assertThat(this.mail.sent).isEmpty();
		assertThatThrownBy(() -> this.sender.render("welcome", Map.of())).hasMessageContaining("displayName");
	}

	@Test
	void theSmtpSenderIsUsedOnlyWithAMailHost() {
		ApplicationContextRunner runner = new ApplicationContextRunner()
			.withUserConfiguration(LoggingEmailSender.class, SmtpEmailSender.class)
			.withBean(JavaMailSender.class, CapturingMailSender::new)
			.withBean(MailProperties.class, () -> PROPERTIES)
			.withBean(TestAccounts.class, () -> TEST_ACCOUNTS)
			.withBean(Clock.class, Clock::systemUTC);
		runner.run(context -> assertThat(context).getBean(EmailSender.class).isInstanceOf(LoggingEmailSender.class));
		runner.withPropertyValues("spring.mail.host=").run(context -> assertThat(context).getBean(EmailSender.class)
			.isInstanceOf(LoggingEmailSender.class));
		runner.withPropertyValues("spring.mail.host=smtp.example.com").run(context -> assertThat(context).getBean(EmailSender.class)
			.isInstanceOf(SmtpEmailSender.class));
	}

}
