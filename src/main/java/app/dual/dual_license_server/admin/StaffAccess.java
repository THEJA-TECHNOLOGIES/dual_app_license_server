package app.dual.dual_license_server.admin;

import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import lombok.RequiredArgsConstructor;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.auth.EmailCodeService;
import app.dual.dual_license_server.common.exception.ApiException;
import app.dual.dual_license_server.common.exception.ErrorCode;
import app.dual.dual_license_server.common.security.DataCipher;
import app.dual.dual_license_server.common.security.Totp;

/** The calling staff member with a role check, and TOTP checks (sign-in and step-up) with the replay guard. */
@Component
@RequiredArgsConstructor
public class StaffAccess {

	private final StaffRepository staff;

	private final DataCipher cipher;

	private final EmailCodeService codes;

	private final ReactiveMongoTemplate mongo;

	private final Clock clock;

	/** The ACTIVE caller if their current role is one of {@code allowed}; else 403 {@code /problems/admin-role-required}. */
	public Mono<Staff> caller(StaffPrincipal principal, StaffRole... allowed) {
		return this.staff.findById(principal.staffId())
			.filter(member -> member.status() == Staff.Status.ACTIVE)
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.UNAUTHORIZED)))
			.filter(member -> Arrays.asList(allowed).contains(member.role()))
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.ADMIN_ROLE_REQUIRED)));
	}

	/** 400 with one field error, as bean validation reports them. */
	public static ApiException badField(String field, String message) {
		return new ApiException(ErrorCode.BAD_REQUEST, "Invalid request content.")
			.with("errors", List.of(Map.of("field", field, "message", message)));
	}

	/** {@code page} from 0 and {@code size} 1 to 100, else 400. */
	static Mono<Void> validPage(int page, int size) {
		if (page < 0) {
			return Mono.error(badField("page", "must be 0 or more"));
		}
		if (size < 1 || size > 100) {
			return Mono.error(badField("size", "must be between 1 and 100"));
		}
		return Mono.empty();
	}

	/** Whether the member has an authenticator; an INVITED one may have a secret they never confirmed. */
	public static boolean hasAuthenticator(Staff member) {
		return member.totpSecretEnc() != null && member.status() != Staff.Status.INVITED;
	}

	/**
	 * Step-up: a fresh authenticator code, or the emailed code for a member without an authenticator,
	 * else 401 {@code /problems/step-up-required}. Returns the staff member after the check.
	 */
	public Mono<Staff> stepUp(Staff member, String code) {
		return (hasAuthenticator(member) ? accept(member, code) : acceptEmailed(member, code))
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.STEP_UP_REQUIRED)));
	}

	/** Step-up to replace or remove an authenticator, which may be on a lost phone: the emailed code works too. */
	Mono<Staff> stepUpOrEmailed(Staff member, String code) {
		return accept(member, code).switchIfEmpty(Mono.defer(() -> acceptEmailed(member, code)))
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.STEP_UP_REQUIRED)));
	}

	/** Empty when the emailed code is missing, wrong, used or expired; too many tries stays 429. */
	private Mono<Staff> acceptEmailed(Staff member, String code) {
		if (!StringUtils.hasText(code)) {
			return Mono.empty();
		}
		return this.codes.verifyStepUp(member.email(), code).map(_ -> member)
			.onErrorResume(error -> ApiException.is(error, ErrorCode.INVALID_CODE) || ApiException.is(error, ErrorCode.CODE_EXPIRED),
					_ -> Mono.empty());
	}

	/**
	 * Accepts {@code code} once: it must match the current step or one either side and be later
	 * than {@code totpLastStep}, which is then moved forward atomically (so a step is never used
	 * twice, for sign-in or step-up). Empty when the code is wrong or already used.
	 */
	Mono<Staff> accept(Staff member, String code) {
		if (member.totpSecretEnc() == null) {
			return Mono.empty();
		}
		Instant now = this.clock.instant();
		long step = Totp.matchingStep(this.cipher.decrypt(member.totpSecretEnc()), code, now, member.totpLastStep());
		if (step < 0) {
			return Mono.empty();
		}
		Query unused = Query.query(Criteria.where("_id").is(member.id()).and("totpLastStep").lt(step));
		return this.mongo.findAndModify(unused, new Update().set("totpLastStep", step),
				FindAndModifyOptions.options().returnNew(true), Staff.class);
	}

}
