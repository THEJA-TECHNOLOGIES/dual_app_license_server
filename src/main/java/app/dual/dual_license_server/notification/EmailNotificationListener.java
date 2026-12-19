package app.dual.dual_license_server.notification;

import java.time.Clock;
import java.util.List;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.admin.event.StaffInvitedEvent;
import app.dual.dual_license_server.business.Workspace;
import app.dual.dual_license_server.business.WorkspaceRepository;
import app.dual.dual_license_server.common.PlanProperties;
import app.dual.dual_license_server.common.security.SignedOutForSafetyEvent;
import app.dual.dual_license_server.device.DeviceRepository;
import app.dual.dual_license_server.device.DeviceService;
import app.dual.dual_license_server.business.event.BusinessDeletionRequestedEvent;
import app.dual.dual_license_server.business.event.BusinessOwnerInvitedEvent;
import app.dual.dual_license_server.business.event.MemberInvitedEvent;
import app.dual.dual_license_server.device.event.DeviceAddedEvent;
import app.dual.dual_license_server.user.User;
import app.dual.dual_license_server.user.UserService;
import app.dual.dual_license_server.user.event.AccountDeletedEvent;
import app.dual.dual_license_server.user.event.UserSignedUpEvent;

/**
 * Emails sent when events happen (welcome, new device, invites, signed out for safety, account
 * deleted); values the events don't carry are looked up here. (Sign-in codes are not events:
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

	private final DeviceService devices;

	private final DeviceRepository deviceRepository;

	private final WorkspaceRepository workspaces;

	private final PlanProperties plans;

	private final Clock clock;

	private final MailProperties mail;

	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
	void onUserSignedUp(UserSignedUpEvent event) {
		if (event.email() != null) {
			send("welcome", this.users.findById(event.userId())
				.mapNotNull(User::displayName)
				.defaultIfEmpty("")
				.flatMap(name -> this.sender.sendWelcome(event.email(), name)));
		}
	}

	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
	void onDeviceAdded(DeviceAddedEvent event) {
		send("new device", this.users.findById(event.userId())
			.filter(user -> user.email() != null)
			.flatMap(user -> this.devices.countAppDevices(user.id())
				.zipWith(this.devices.deviceLimit(user.id(), user.planCode()))
				.flatMap(counts -> this.sender.sendNewDeviceAlert(user.email(), user.displayName(), event.platform(), event.model(),
						counts.getT1(), counts.getT2(), this.clock.instant()))));
	}

	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
	void onBusinessOwnerInvited(BusinessOwnerInvitedEvent event) {
		int included = this.plans.limits(event.planCode()).includedSeats();
		send("owner invite", this.sender.sendOwnerInvite(event.email(), event.ownerName(), event.businessName(), event.planCode(),
				(included > 0) ? included : event.seats(), event.token(), event.expiresAt()));
	}

	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
	void onMemberInvited(MemberInvitedEvent event) {
		List<String> ids = (event.workspaceIds() == null) ? List.of() : event.workspaceIds();
		send("member invite", this.workspaces.findAllById(ids)
			.map(Workspace::name)
			.collectList()
			.flatMap(names -> this.sender.sendBusinessInvite(event.email(), event.businessName(), event.inviterName(),
					event.businessRole(), names, event.token(), event.expiresAt())));
	}

	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
	void onStaffInvited(StaffInvitedEvent event) {
		send("staff invite", this.sender.sendStaffInvite(event.email(), event.name(), event.role(), event.inviterName(), event.consoleUrl()));
	}

	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
	void onSignedOutForSafety(SignedOutForSafetyEvent event) {
		send("signed out for safety", this.users.findById(event.userId())
			.filter(user -> user.email() != null)
			.flatMap(user -> this.deviceRepository.findById(event.deviceId())
				.flatMap(device -> this.sender.sendSignedOutForSafety(user.email(), user.displayName(), device.platform(),
						device.model(), event.revokedAt()))));
	}

	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
	void onAccountDeleted(AccountDeletedEvent event) {
		send("account deleted", this.sender.sendAccountDeleted(event.email(), event.displayName(), event.deletedAt()));
	}

	/** Tells Theja support; skipped when {@code app.mail.support-email} is empty. */
	@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
	void onBusinessDeletionRequested(BusinessDeletionRequestedEvent event) {
		if (StringUtils.hasText(this.mail.supportEmail())) {
			send("deletion request", this.sender.sendDeletionRequest(this.mail.supportEmail(), event.businessName(), event.businessId(),
					event.reason(), event.requestedAt()));
		}
	}

	private static void send(String kind, Mono<Void> sending) {
		sending.subscribe(null, error -> log.warn("Could not send {} email: {}", kind, error.toString()));
	}

}
