package app.dual.dual_license_server.admin;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.admin.dto.response.AdminPendingSignInResponse;
import app.dual.dual_license_server.admin.mapper.AdminMapper;
import app.dual.dual_license_server.auth.EmailCodeService;
import app.dual.dual_license_server.auth.SignInBudget;
import app.dual.dual_license_server.common.Hashes;
import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.common.exception.ApiException;
import app.dual.dual_license_server.common.exception.ErrorCode;
import app.dual.dual_license_server.common.ratelimit.RateLimiter;
import app.dual.dual_license_server.common.security.DataCipher;
import app.dual.dual_license_server.common.security.Totp;

/**
 * Staff sign-in: an emailed code (staff emails are in the allowed domain), then a TOTP code;
 * staff without an authenticator add one or skip it (not with {@code app.admin.require-totp}); refresh with rotation and logout. Tokens, codes and secrets
 * are never logged; refresh tokens and pending tokens are stored as SHA-256 only.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminAuthService {

	static final Duration PENDING_TTL = Duration.ofMinutes(5);

	static final int MAX_WRONG_CODES = 5;

	static final Duration SESSION_TTL = Duration.ofHours(8);

	static final Duration IDLE_TIMEOUT = Duration.ofMinutes(30);

	private final AdminProperties properties;

	private final EmailCodeService codes;

	private final StaffRepository staff;

	private final StaffSessionRepository sessions;

	private final StaffAccess access;

	private final AdminTokenService tokens;

	private final AdminMapper mapper;

	private final DataCipher cipher;

	private final RateLimiter rateLimiter;

	private final ReactiveMongoTemplate mongo;

	private final Clock clock;

	/**
	 * {@code POST /admin/v1/auth/email/start}: always completes the same way. A code is sent only
	 * to an email in the allowed domain that belongs to INVITED or ACTIVE staff, or to the
	 * bootstrap Owner email while there is no OWNER (which creates the INVITED Owner).
	 */
	public Mono<Void> emailStart(String email, String ip) {
		String normalized = EmailCodeService.normalize(email);
		log.info("Admin sign-in email start: email={}", normalized);
		Mono<Boolean> eligible = !inAllowedDomain(normalized) ? Mono.just(false)
				: this.staff.findByEmail(normalized)
					.switchIfEmpty(Mono.defer(() -> bootstrapOwner(normalized)))
					.map(member -> member.status() != Staff.Status.DISABLED)
					.defaultIfEmpty(false);
		return this.codes.startStaff(normalized, ip, eligible);
	}

	/**
	 * {@code POST /admin/v1/auth/email/verify}: a good code (else 401 {@code /problems/invalid-code})
	 * gives a {@code pendingToken} for the TOTP step: {@code next: TOTP}, or without an
	 * authenticator {@code CHOOSE} (add one or skip; {@code ENROLL} when it is required) with a new secret. Unknown and DISABLED staff get 403 {@code /problems/admin-not-staff}.
	 */
	public Mono<AdminPendingSignInResponse> emailVerify(String email, String code, String ip) {
		log.info("Admin sign-in email verify: email={}", EmailCodeService.normalize(email));
		SignInBudget budget = SignInBudget.ADMIN_CODE_CHECK;
		return this.rateLimiter.check(budget.keyPrefix + ip, budget.perHour, SignInBudget.WINDOW)
			.then(this.codes.verifyStaff(email, code))
			.filter(this::inAllowedDomain)
			.flatMap(this.staff::findByEmail)
			.filter(member -> member.status() != Staff.Status.DISABLED)
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.ADMIN_NOT_STAFF)))
			.flatMap(member -> {
				if (StaffAccess.hasAuthenticator(member)) {
					return pending(member, null).map(token -> new AdminPendingSignInResponse(token, AdminPendingSignInResponse.Next.TOTP,
							null, null));
				}
				// Kept on the pending sign-in only, so a skipped or half-done enrolment never lingers.
				String secret = Totp.newSecret();
				return pending(member, this.cipher.encrypt(secret))
					.map(token -> new AdminPendingSignInResponse(token,
							this.properties.requireTotp() ? AdminPendingSignInResponse.Next.ENROLL
									: AdminPendingSignInResponse.Next.CHOOSE,
							Totp.otpauthUri(member.email(), secret), secret));
			});
	}

	/**
	 * {@code POST /admin/v1/auth/totp}: a good code ends the pending sign-in and starts a session
	 * (INVITED staff become ACTIVE). Wrong: 401 {@code /problems/invalid-totp}; the fifth wrong code
	 * also ends the pending sign-in.
	 */
	public Mono<AdminSession> totp(String pendingToken, String code, String ip) {
		SignInBudget budget = SignInBudget.ADMIN_TOTP;
		Instant now = this.clock.instant();
		String id = Hashes.sha256(pendingToken);
		return this.rateLimiter.check(budget.keyPrefix + ip, budget.perHour, SignInBudget.WINDOW)
			.then(this.mongo.findById(id, StaffPendingSignIn.class))
			.filter(pending -> pending.expiresAt().isAfter(now))
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.INVALID_PENDING_SIGN_IN)))
			.flatMap(pending -> this.staff.findById(pending.staffId())
				.filter(member -> member.status() != Staff.Status.DISABLED)
				.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.ADMIN_NOT_STAFF)))
				.flatMap(member -> (pending.secretEnc() != null) ? enrol(pending, withoutAuthenticator(member.id()), code)
						: this.access.accept(member, code)
					.switchIfEmpty(Mono.defer(() -> wrongCode(id)))
					// Single use: whoever removes the pending sign-in first continues.
					.flatMap(accepted -> this.mongo.findAndRemove(Query.query(Criteria.where("_id").is(id)), StaffPendingSignIn.class)
						.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.INVALID_PENDING_SIGN_IN)))
						.thenReturn(accepted))))
			.flatMap(member -> this.staff.save(member.withStatus(Staff.Status.ACTIVE).withLastActiveAt(now)))
			.flatMap(member -> startSession(member, ip, now));
	}

	/**
	 * {@code POST /admin/v1/auth/skip-totp}: starts the session of a {@code next: CHOOSE} sign-in without
	 * an authenticator (INVITED staff become ACTIVE). 403 {@code /problems/totp-enrolment-required} when
	 * one is required; the token of a sign-in that asks for an existing authenticator is refused.
	 */
	public Mono<AdminSession> skipTotp(String pendingToken, String ip) {
		if (this.properties.requireTotp()) {
			return Mono.error(new ApiException(ErrorCode.TOTP_ENROLMENT_REQUIRED));
		}
		SignInBudget budget = SignInBudget.ADMIN_TOTP;
		Instant now = this.clock.instant();
		Query skippable = Query.query(Criteria.where("_id").is(Hashes.sha256(pendingToken)).and("secretEnc").ne(null)
			.and("expiresAt").gt(now));
		return this.rateLimiter.check(budget.keyPrefix + ip, budget.perHour, SignInBudget.WINDOW)
			.then(this.mongo.findAndRemove(skippable, StaffPendingSignIn.class))
			.flatMap(pending -> this.mongo.findAndModify(withoutAuthenticator(pending.staffId()),
					new Update().set("status", Staff.Status.ACTIVE).set("lastActiveAt", now).unset("totpSecretEnc"),
					FindAndModifyOptions.options().returnNew(true), Staff.class))
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.INVALID_PENDING_SIGN_IN)))
			.flatMap(member -> startSession(member, ip, now));
	}

	/** {@code POST /admin/v1/auth/step-up/email}: a code for a sensitive action to the signed-in member. */
	public Mono<Void> stepUpEmail(StaffPrincipal principal) {
		return this.access.caller(principal, StaffRole.values())
			.flatMap(caller -> this.codes.startStepUp(caller.email(), caller.name()));
	}

	/** The member while they are not disabled and have no (confirmed) authenticator. */
	private static Query withoutAuthenticator(String staffId) {
		return Query.query(Criteria.where("_id").is(staffId).and("status").ne(Staff.Status.DISABLED)
			.orOperator(Criteria.where("status").is(Staff.Status.INVITED), Criteria.where("totpSecretEnc").isNull()));
	}

	/**
	 * Makes the pending secret the authenticator of the member {@code target} matches, given a good code
	 * from it. A wrong code counts ({@link #wrongCode}); a used pending or a member who no longer
	 * matches is 401 {@code /problems/invalid-pending-sign-in}.
	 */
	Mono<Staff> enrol(StaffPendingSignIn pending, Query target, String code) {
		Instant now = this.clock.instant();
		long step = Totp.matchingStep(this.cipher.decrypt(pending.secretEnc()), code, now, 0);
		if (step < 0) {
			return wrongCode(pending.id());
		}
		return this.mongo.findAndRemove(Query.query(Criteria.where("_id").is(pending.id()).and("secretEnc").is(pending.secretEnc())),
				StaffPendingSignIn.class)
			.flatMap(_ -> this.mongo.findAndModify(target, new Update().set("totpSecretEnc", pending.secretEnc())
				.set("totpLastStep", step).set("totpEnrolledAt", now), FindAndModifyOptions.options().returnNew(true), Staff.class))
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.INVALID_PENDING_SIGN_IN)));
	}

	/**
	 * {@code POST /admin/v1/auth/refresh}: rotates the refresh token. A revoked session, one past
	 * its 8 hours or idle for 30 minutes, or an unknown token is 401 {@code /problems/admin-session-expired}.
	 */
	public Mono<AdminSession> refresh(String refreshToken, String ip) {
		SignInBudget budget = SignInBudget.ADMIN_REFRESH;
		Instant now = this.clock.instant();
		String next = Hashes.randomToken();
		Query live = Query.query(Criteria.where("refreshTokenHash").is(Hashes.sha256(refreshToken))
			.and("revokedAt").isNull()
			.and("expiresAt").gt(now)
			.and("lastUsedAt").gt(now.minus(IDLE_TIMEOUT)));
		return this.rateLimiter.check(budget.keyPrefix + ip, budget.perHour, SignInBudget.WINDOW)
			.then(this.mongo.findAndModify(live, new Update().set("refreshTokenHash", Hashes.sha256(next)).set("lastUsedAt", now),
					FindAndModifyOptions.options().returnNew(true), StaffSession.class))
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.ADMIN_SESSION_EXPIRED)))
			.flatMap(session -> this.staff.findById(session.staffId())
				.filter(member -> member.status() == Staff.Status.ACTIVE)
				.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.ADMIN_SESSION_EXPIRED)))
				// Only this field: saving the whole document could undo a role, status or authenticator change.
				.flatMap(member -> this.mongo.updateFirst(Query.query(Criteria.where("_id").is(member.id())),
						new Update().set("lastActiveAt", now), Staff.class).thenReturn(member))
				.map(member -> new AdminSession(this.mapper.toSession(this.tokens.issue(member, session.id()), member), next,
						session.expiresAt())));
	}

	/** {@code POST /admin/v1/auth/logout}: revokes the session of this refresh token; unknown tokens are ignored. */
	public Mono<Void> logout(String refreshToken) {
		Query query = Query.query(Criteria.where("refreshTokenHash").is(Hashes.sha256(refreshToken)).and("revokedAt").isNull());
		return this.mongo.updateFirst(query, new Update().set("revokedAt", this.clock.instant()), StaffSession.class).then();
	}

	/** Ends every live session of a staff member (disabled or removed). */
	Mono<Void> revokeSessions(String staffId) {
		Query query = Query.query(Criteria.where("staffId").is(staffId).and("revokedAt").isNull());
		return this.mongo.updateMulti(query, new Update().set("revokedAt", this.clock.instant()), StaffSession.class).then();
	}

	boolean inAllowedDomain(String normalizedEmail) {
		String domain = (this.properties.allowedDomain() == null) ? ""
				: this.properties.allowedDomain().trim().toLowerCase(Locale.ROOT);
		return !domain.isEmpty() && normalizedEmail.endsWith("@" + domain);
	}

	/** {@code bootstrap-owner-email} becomes an INVITED OWNER while the staff collection has no OWNER. */
	private Mono<Staff> bootstrapOwner(String email) {
		String bootstrap = this.properties.bootstrapOwnerEmail();
		if (!StringUtils.hasText(bootstrap) || !EmailCodeService.normalize(bootstrap).equals(email)) {
			return Mono.empty();
		}
		return this.staff.existsByRole(StaffRole.OWNER)
			.filter(exists -> !exists)
			.flatMap(_ -> this.staff.insert(Staff.builder()
				.id(Ids.newId())
				.email(email)
				.name(email)
				.role(StaffRole.OWNER)
				.status(Staff.Status.INVITED)
				.createdAt(this.clock.instant())
				.build()))
			.onErrorResume(DuplicateKeyException.class, _ -> this.staff.findByEmail(email));
	}

	private Mono<String> pending(Staff member, String secretEnc) {
		String token = Hashes.randomToken();
		return this.mongo.insert(new StaffPendingSignIn(Hashes.sha256(token), member.id(), 0,
				this.clock.instant().plus(PENDING_TTL), secretEnc)).thenReturn(token);
	}

	/** Counts a wrong code; the fifth removes the pending sign-in. Always 401 {@code /problems/invalid-totp}. */
	private Mono<Staff> wrongCode(String pendingId) {
		return this.mongo.findAndModify(Query.query(Criteria.where("_id").is(pendingId)), new Update().inc("attempts", 1),
				FindAndModifyOptions.options().returnNew(true), StaffPendingSignIn.class)
			.filter(pending -> pending.attempts() >= MAX_WRONG_CODES)
			.flatMap(pending -> this.mongo.remove(Query.query(Criteria.where("_id").is(pending.id())), StaffPendingSignIn.class))
			.then(Mono.error(new ApiException(ErrorCode.INVALID_TOTP)));
	}

	private Mono<AdminSession> startSession(Staff member, String ip, Instant now) {
		String refresh = Hashes.randomToken();
		StaffSession session = StaffSession.builder()
			.id(Ids.newId())
			.staffId(member.id())
			.refreshTokenHash(Hashes.sha256(refresh))
			.createdAt(now)
			.lastUsedAt(now)
			.expiresAt(now.plus(SESSION_TTL))
			.ip(ip)
			.build();
		return this.sessions.insert(session)
			.map(saved -> new AdminSession(this.mapper.toSession(this.tokens.issue(member, saved.id()), member), refresh,
					saved.expiresAt()));
	}

}
