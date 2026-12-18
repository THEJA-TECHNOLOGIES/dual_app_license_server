package app.dual.dual_license_server.notification;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.admin.event.StaffInvitedEvent;
import app.dual.dual_license_server.business.BusinessRole;
import app.dual.dual_license_server.business.event.BusinessOwnerInvitedEvent;
import app.dual.dual_license_server.business.event.MemberInvitedEvent;
import app.dual.dual_license_server.device.event.DeviceAddedEvent;
import app.dual.dual_license_server.user.UserService;
import app.dual.dual_license_server.user.event.UserSignedUpEvent;

/**
 * Welcome and new-device emails, sent when auth events happen. (Sign-in codes are not events:
 * {@code EmailCodeService} sends them within the request, so a failure reaches the caller.) An event published inside a transaction (with
 * {@code TransactionalEventPublisher}) is handled only after commit and dropped on rollback;
 * one published outside a transaction is handled at once ({@code fallbackExecution}). Sending is
 * subscribed here and not awaited, so it never blocks or fails the request; errors are logged.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class EmailNotificationListener {

	private final EmailSender sender;

	private final UserService users;

	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
	void onUserSignedUp(UserSignedUpEvent event) {
		if (event.email() != null) {
			send("welcome", this.sender.sendWelcome(event.email()));
		}
	}

	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
	void onDeviceAdded(DeviceAddedEvent event) {
		send("new device", this.users.findById(event.userId())
			.filter(user -> user.email() != null)
			.flatMap(user -> this.sender.sendNewDeviceAlert(user.email(), event.platform(), event.model())));
	}

	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
	void onBusinessOwnerInvited(BusinessOwnerInvitedEvent event) {
		send("owner invite", this.sender.sendBusinessInvite(event.email(), event.businessName(), null, BusinessRole.OWNER,
				event.token(), event.expiresAt()));
	}

	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
	void onMemberInvited(MemberInvitedEvent event) {
		send("member invite", this.sender.sendBusinessInvite(event.email(), event.businessName(), event.inviterName(),
				event.businessRole(), event.token(), event.expiresAt()));
	}

	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
	void onStaffInvited(StaffInvitedEvent event) {
		send("staff invite", this.sender.sendStaffInvite(event.email(), event.name(), event.consoleUrl()));
	}

	private static void send(String kind, Mono<Void> sending) {
		sending.subscribe(null, error -> log.warn("Could not send {} email: {}", kind, error.toString()));
	}

}
