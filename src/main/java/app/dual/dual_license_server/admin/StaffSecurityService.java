package app.dual.dual_license_server.admin;

import java.time.Clock;
import java.time.Instant;
import java.util.List;

import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.admin.dto.response.StaffSecurityResponse;
import app.dual.dual_license_server.admin.dto.response.StaffTotpSetupResponse;
import app.dual.dual_license_server.admin.mapper.AdminMapper;
import app.dual.dual_license_server.common.exception.ApiException;
import app.dual.dual_license_server.common.exception.ErrorCode;
import app.dual.dual_license_server.common.security.DataCipher;
import app.dual.dual_license_server.common.security.Totp;

/** The signed-in staff member's own authenticator and sessions ({@code /admin/v1/me}). */
@Service
@RequiredArgsConstructor
public class StaffSecurityService {

	private final StaffAccess access;

	private final StaffAuditService audit;

	private final AdminAuthService auth;

	private final AdminProperties properties;

	private final ReactiveMongoTemplate mongo;

	private final DataCipher cipher;

	private final AdminMapper mapper;

	private final Clock clock;

	/** {@code GET /admin/v1/me/security}: the authenticator and the sessions that still work, newest first. */
	public Mono<StaffSecurityResponse> security(StaffPrincipal principal) {
		Instant now = this.clock.instant();
		return this.access.caller(principal, StaffRole.values()).flatMap(caller -> {
			Query live = Query.query(Criteria.where("staffId").is(caller.id()).and("revokedAt").isNull().and("expiresAt").gt(now)
				.and("lastUsedAt").gt(now.minus(AdminAuthService.IDLE_TIMEOUT))).with(Sort.by(Sort.Direction.DESC, "createdAt"));
			return this.mongo.find(live, StaffSession.class)
				.map(session -> this.mapper.toSecuritySession(session, session.id().equals(principal.sessionId())))
				.collectList()
				.map(sessions -> new StaffSecurityResponse(StaffAccess.hasAuthenticator(caller), caller.totpEnrolledAt(), sessions));
		});
	}

	/** {@code POST /admin/v1/me/totp/start}: step-up, then a new secret; the current authenticator keeps working. */
	public Mono<StaffTotpSetupResponse> startTotp(StaffPrincipal principal, String totpCode) {
		return this.access.caller(principal, StaffRole.values())
			.flatMap(caller -> this.access.stepUpOrEmailed(caller, totpCode))
			.flatMap(caller -> {
				String secret = Totp.newSecret();
				return this.mongo.save(new StaffPendingSignIn(enrolmentId(caller.id()), caller.id(), 0,
						this.clock.instant().plus(AdminAuthService.PENDING_TTL), this.cipher.encrypt(secret)))
					.thenReturn(new StaffTotpSetupResponse(Totp.otpauthUri(caller.email(), secret), secret));
			});
	}

	/**
	 * {@code POST /admin/v1/me/totp/confirm}: a code from the new secret makes it the authenticator.
	 * Audited {@code staff.totp-enrol} or {@code staff.totp-replace}.
	 */
	public Mono<Void> confirmTotp(StaffPrincipal principal, String code) {
		return this.access.caller(principal, StaffRole.values()).flatMap(caller -> {
			boolean replace = StaffAccess.hasAuthenticator(caller);
			Query unchanged = Query.query(Criteria.where("_id").is(caller.id()).and("status").is(Staff.Status.ACTIVE)
				.and("totpSecretEnc").is(caller.totpSecretEnc()));
			return this.mongo.findById(enrolmentId(caller.id()), StaffPendingSignIn.class)
				.filter(pending -> pending.expiresAt().isAfter(this.clock.instant()))
				.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.INVALID_PENDING_SIGN_IN)))
				.flatMap(pending -> this.auth.enrol(pending, unchanged, code))
				.flatMap(_ -> record(caller, replace ? "staff.totp-replace" : "staff.totp-enrol"));
		});
	}

	/** {@code DELETE /admin/v1/me/totp}: step-up; 409 {@code /problems/totp-required} while one is required. */
	public Mono<Void> removeTotp(StaffPrincipal principal, String totpCode) {
		return this.access.caller(principal, StaffRole.values()).flatMap(caller -> {
			if (this.properties.requireTotp()) {
				return Mono.error(new ApiException(ErrorCode.TOTP_REQUIRED));
			}
			if (!StaffAccess.hasAuthenticator(caller)) {
				return Mono.empty();
			}
			return this.access.stepUpOrEmailed(caller, totpCode)
				.then(clearAuthenticator(caller.id()))
				.then(record(caller, "staff.totp-remove"));
		});
	}

	/** Removes the member's authenticator, and with it any unfinished sign-in or enrolment. */
	Mono<Void> clearAuthenticator(String staffId) {
		return this.mongo.updateFirst(Query.query(Criteria.where("_id").is(staffId)),
				new Update().unset("totpSecretEnc").unset("totpEnrolledAt").set("totpLastStep", 0L), Staff.class)
			.then(this.mongo.remove(Query.query(Criteria.where("staffId").is(staffId)), StaffPendingSignIn.class))
			.then();
	}

	private Mono<Void> record(Staff caller, String action) {
		return this.audit.record(caller, StaffAuditService.Entry.builder()
			.action(action)
			.targetType("staff")
			.targetId(caller.id())
			.targetLabel(caller.name())
			.build());
	}

	private static String enrolmentId(String staffId) {
		return "enrol:" + staffId;
	}

}
