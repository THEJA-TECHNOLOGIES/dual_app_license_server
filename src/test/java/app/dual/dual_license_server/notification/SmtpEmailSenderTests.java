package app.dual.dual_license_server.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;

import app.dual.dual_license_server.business.BusinessRole;
import app.dual.dual_license_server.device.Device.Platform;

/** The SMTP sender against a capturing JavaMailSender: subjects, recipients, filled and escaped templates. */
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
			"https://site.example.com");

	static final Instant WHEN = Instant.parse("2026-12-18T05:00:00Z");

	final CapturingMailSender mail = new CapturingMailSender();

	final SmtpEmailSender sender = new SmtpEmailSender(this.mail, PROPERTIES, "", Clock.systemUTC());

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
		assertThat(html(last())).contains("https://example.com/download?invite=tok123").contains("Client A, Client B").contains("Admin");

		this.sender.sendOwnerInvite("o@example.com", "Owner", "Acme", "business-plus", 5, "tok456", WHEN).block();
		assertRendered("o@example.com", "Set up Acme on Dual App");
		assertThat(html(last())).contains("https://console.example.com/invite/tok456").contains("Business Plus").contains("Monthly");

		this.sender.sendSignedOutForSafety("a@example.com", "Ann", Platform.WINDOWS, null, WHEN).block();
		assertRendered("a@example.com", "We signed you out of Dual App on Windows");

		this.sender.sendAccountDeleted("a@example.com", "Ann", WHEN).block();
		assertRendered("a@example.com", "Your Dual App account is deleted");

		this.sender.sendStaffInvite("s@theja.in", "Sam", "https://admin.example.com").block();
		assertThat(last().getSubject()).isEqualTo("You're invited to Theja Admin");
		assertThat(html(last())).contains("https://admin.example.com");
	}

	@Test
	void aMissingValueFailsTheSendAndSendsNothing() {
		MailProperties noLogo = new MailProperties("Dual App <no-reply@example.com>", null, "s", "p", "t", "o", "d", "v", "r", "c", "w");
		SmtpEmailSender broken = new SmtpEmailSender(this.mail, noLogo, "", Clock.systemUTC());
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
			.withBean(Clock.class, Clock::systemUTC);
		runner.run(context -> assertThat(context).getBean(EmailSender.class).isInstanceOf(LoggingEmailSender.class));
		runner.withPropertyValues("spring.mail.host=").run(context -> assertThat(context).getBean(EmailSender.class)
			.isInstanceOf(LoggingEmailSender.class));
		runner.withPropertyValues("spring.mail.host=smtp.example.com").run(context -> assertThat(context).getBean(EmailSender.class)
			.isInstanceOf(SmtpEmailSender.class));
	}

}
