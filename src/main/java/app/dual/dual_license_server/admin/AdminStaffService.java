package app.dual.dual_license_server.admin;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.admin.dto.request.StaffInviteRequest;
import app.dual.dual_license_server.admin.dto.request.StaffUpdateRequest;
import app.dual.dual_license_server.admin.dto.response.StaffResponse;
import app.dual.dual_license_server.admin.event.StaffInvitedEvent;
import app.dual.dual_license_server.admin.event.StaffTotpResetEvent;
import app.dual.dual_license_server.admin.mapper.AdminMapper;
import app.dual.dual_license_server.auth.EmailCodeService;
import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.common.exception.ApiException;
import app.dual.dual_license_server.common.exception.ErrorCode;
import app.dual.dual_license_server.notification.MailProperties;

/**
 * Staff management, OWNER only. The last ACTIVE OWNER can't be demoted, disabled or removed, and
 * nobody changes themselves. Role and status changes and removal need a step-up code; disabling
 * ends the staff member's sessions. Staff are never deleted once they have signed in (audit).
 */
@Service
@RequiredArgsConstructor
public class AdminStaffService {

	private final StaffRepository staff;

	private final StaffAccess access;

	private final StaffAuditService audit;

	private final AdminAuthService auth;

	private final StaffSecurityService security;

	private final AdminProperties properties;

	private final MailProperties mail;

	private final AdminMapper mapper;

	private final ApplicationEventPublisher events;

	private final Clock clock;

	/** {@code GET /admin/v1/staff}: oldest first. */
	public Mono<List<StaffResponse>> list(StaffPrincipal principal) {
		return this.access.caller(principal, StaffRole.OWNER)
			.then(this.staff.findAllByOrderByCreatedAtAsc().map(this.mapper::toStaff).collectList());
	}

	/**
	 * {@code POST /admin/v1/staff}: an INVITED staff member (email in the allowed domain, else 400;
	 * already staff: 409 {@code /problems/email-in-use}) and an invite email.
	 */
	public Mono<StaffResponse> invite(StaffPrincipal principal, StaffInviteRequest request) {
		String email = EmailCodeService.normalize(request.email());
		String domain = (this.properties.allowedDomain() == null) ? "" : this.properties.allowedDomain().trim().toLowerCase(Locale.ROOT);
		if (domain.isEmpty() || !email.endsWith("@" + domain)) {
			return Mono.error(StaffAccess.badField("email", "must be in the allowed Google Workspace domain"));
		}
		return this.access.caller(principal, StaffRole.OWNER)
			.flatMap(caller -> this.staff.insert(Staff.builder()
				.id(Ids.newId())
				.email(email)
				.name(request.name().trim())
				.role(request.role())
				.status(Staff.Status.INVITED)
				.invitedBy(caller.id())
				.createdAt(this.clock.instant())
				.build())
				.onErrorMap(DuplicateKeyException.class, _ -> new ApiException(ErrorCode.EMAIL_IN_USE, "This email is already staff."))
				.flatMap(invited -> record(caller, "staff.invite", invited, request.reason(), Map.of("role", invited.role().name()))
					.doOnSuccess(_ -> this.events.publishEvent(new StaffInvitedEvent(invited.email(), invited.name(),
							this.mail.siteUrl() + "/admin", invited.role(), caller.name())))
					.thenReturn(this.mapper.toStaff(invited))));
	}

	/**
	 * {@code PATCH /admin/v1/staff/{id}}: a new role and/or status ACTIVE or DISABLED. Disabling
	 * ends their sessions; enabling a member who never signed in makes them INVITED again.
	 */
	public Mono<StaffResponse> update(StaffPrincipal principal, String id, StaffUpdateRequest request) {
		if (request.role() == null && request.status() == null) {
			return Mono.error(StaffAccess.badField("role", "role or status is required"));
		}
		if (request.status() == Staff.Status.INVITED) {
			return Mono.error(StaffAccess.badField("status", "must be ACTIVE or DISABLED"));
		}
		return this.access.caller(principal, StaffRole.OWNER)
			.flatMap(caller -> target(id)
				.flatMap(target -> {
					boolean demote = request.role() != null && request.role() != StaffRole.OWNER;
					boolean disable = request.status() == Staff.Status.DISABLED;
					return notLastOwner(target, demote || disable).then(notSelf(caller, target)).thenReturn(target);
				})
				.flatMap(target -> this.access.stepUp(caller, request.totpCode()).thenReturn(target))
				.flatMap(target -> apply(caller, target, request)));
	}

	/**
	 * {@code DELETE /admin/v1/staff/{id}}: an INVITED member is deleted, an ACTIVE one disabled (kept
	 * for the audit) with their sessions ended.
	 */
	public Mono<Void> remove(StaffPrincipal principal, String id, String reason, String totpCode) {
		return this.access.caller(principal, StaffRole.OWNER)
			.flatMap(caller -> target(id)
				.flatMap(target -> notLastOwner(target, true).then(notSelf(caller, target)).thenReturn(target))
				.flatMap(target -> this.access.stepUp(caller, totpCode).thenReturn(target))
				.flatMap(target -> {
					Mono<Void> removal = (target.status() == Staff.Status.INVITED) ? this.staff.delete(target)
							: this.staff.save(target.withStatus(Staff.Status.DISABLED)).then(this.auth.revokeSessions(target.id()));
					return removal.then(record(caller, "staff.remove", target, reason, Map.of("status", target.status().name())));
				}));
	}

	/**
	 * {@code POST /admin/v1/staff/{id}/totp/reset}: for a lost phone. Clears the member's authenticator,
	 * ends their sessions and emails them; one's own is changed in self-service (409).
	 */
	public Mono<Void> resetTotp(StaffPrincipal principal, String id, String reason, String totpCode) {
		return this.access.caller(principal, StaffRole.OWNER)
			.flatMap(caller -> target(id)
				.flatMap(target -> notSelf(caller, target).thenReturn(target))
				.flatMap(target -> this.access.stepUp(caller, totpCode).thenReturn(target))
				.flatMap(target -> this.security.clearAuthenticator(target.id())
					.then(this.auth.revokeSessions(target.id()))
					.then(record(caller, "staff.totp-reset", target, reason, null))
					.doOnSuccess(_ -> this.events.publishEvent(new StaffTotpResetEvent(target.email(), target.name(), caller.name(),
							this.clock.instant())))));
	}

	private Mono<StaffResponse> apply(Staff caller, Staff target, StaffUpdateRequest request) {
		Staff changed = target;
		Mono<Void> records = Mono.empty();
		if (request.role() != null && request.role() != target.role()) {
			changed = changed.withRole(request.role());
			Map<String, Object> details = new LinkedHashMap<>();
			details.put("from", target.role().name());
			details.put("to", request.role().name());
			records = records.then(record(caller, "staff.role-change", changed, request.reason(), details));
		}
		Mono<Void> sessions = Mono.empty();
		if (request.status() == Staff.Status.DISABLED && target.status() != Staff.Status.DISABLED) {
			changed = changed.withStatus(Staff.Status.DISABLED);
			sessions = this.auth.revokeSessions(target.id());
			records = records.then(record(caller, "staff.disable", changed, request.reason(), null));
		}
		else if (request.status() == Staff.Status.ACTIVE && target.status() == Staff.Status.DISABLED) {
			changed = changed.withStatus((target.totpSecretEnc() == null && target.lastActiveAt() == null) ? Staff.Status.INVITED : Staff.Status.ACTIVE);
			records = records.then(record(caller, "staff.enable", changed, request.reason(), null));
		}
		Mono<Void> after = sessions.then(records);
		return this.staff.save(changed).flatMap(saved -> after.thenReturn(this.mapper.toStaff(saved)));
	}

	private Mono<Staff> target(String id) {
		return this.staff.findById(id).switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.STAFF_NOT_FOUND)));
	}

	/** 409 {@code /problems/last-owner} when {@code losesOwner} would leave no ACTIVE OWNER. */
	private Mono<Void> notLastOwner(Staff target, boolean losesOwner) {
		if (!losesOwner || target.role() != StaffRole.OWNER || target.status() != Staff.Status.ACTIVE) {
			return Mono.empty();
		}
		return this.staff.countByRoleAndStatus(StaffRole.OWNER, Staff.Status.ACTIVE)
			.filter(owners -> owners <= 1)
			.flatMap(_ -> Mono.error(new ApiException(ErrorCode.LAST_OWNER)));
	}

	private static Mono<Void> notSelf(Staff caller, Staff target) {
		return caller.id().equals(target.id()) ? Mono.error(new ApiException(ErrorCode.SELF_CHANGE_NOT_ALLOWED)) : Mono.empty();
	}

	private Mono<Void> record(Staff caller, String action, Staff target, String reason, Map<String, Object> details) {
		return this.audit.record(caller, StaffAuditService.Entry.builder()
			.action(action)
			.targetType("staff")
			.targetId(target.id())
			.targetLabel(target.name())
			.reason(reason)
			.details(details)
			.build());
	}

}
