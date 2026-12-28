package app.dual.dual_license_server.notification;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;

import org.junit.jupiter.api.Test;

import app.dual.dual_license_server.business.event.BusinessDeletionRequestedEvent;

/** A Business deletion request is emailed to support only when {@code app.mail.support-email} is set. */
class DeletionRequestEmailTests {

	static final BusinessDeletionRequestedEvent EVENT = new BusinessDeletionRequestedEvent("biz-1", "Acme", "Closing down",
			Instant.parse("2026-12-18T05:00:00Z"));

	static EmailNotificationListener listener(CapturingEmailSender sender, String supportEmail) {
		MailProperties mail = new MailProperties("Dual App <no-reply@example.com>", null, "s", "p", "t", "o", "d", "v", "r", "c", "w",
				supportEmail);
		return new EmailNotificationListener(sender, null, null, null, null, null, Clock.systemUTC(), mail, null, null);
	}

	@Test
	void supportIsEmailedWhenSet() {
		CapturingEmailSender sender = new CapturingEmailSender();
		listener(sender, "support@theja.test").onBusinessDeletionRequested(EVENT);
		assertThat(sender.deletionRequests()).containsExactly("support@theja.test biz-1");
	}

	@Test
	void nothingIsSentWhenEmpty() {
		CapturingEmailSender sender = new CapturingEmailSender();
		listener(sender, "").onBusinessDeletionRequested(EVENT);
		assertThat(sender.deletionRequests()).isEmpty();
	}

}
