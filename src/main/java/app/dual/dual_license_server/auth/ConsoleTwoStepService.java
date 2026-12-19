package app.dual.dual_license_server.auth;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

import lombok.RequiredArgsConstructor;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.auth.dto.response.ConsoleTotpSetupResponse;
import app.dual.dual_license_server.common.Hashes;
import app.dual.dual_license_server.common.exception.ApiException;
import app.dual.dual_license_server.common.exception.ErrorCode;
import app.dual.dual_license_server.common.security.CurrentPrincipal;
import app.dual.dual_license_server.common.security.DataCipher;
import app.dual.dual_license_server.common.security.Totp;
import app.dual.dual_license_server.device.Device;
import app.dual.dual_license_server.device.Device.Platform;
import app.dual.dual_license_server.device.DeviceInfo;
import app.dual.dual_license_server.user.User;
import app.dual.dual_license_server.user.UserRepository;

/**
 * Optional console 2-step sign-in (TOTP, the admin {@link Totp}): set up, enabled and disabled from
 * a console session; when on, console email sign-in stops at a pending token that
 * {@code POST /v1/auth/console/totp} exchanges with a code. App sign-in never asks.
 */
@Service
@RequiredArgsConstructor
public class ConsoleTwoStepService {

	static final String ISSUER = "Dual App Console";

	static final Duration PENDING_TTL = Duration.ofMinutes(5);

	static final int MAX_WRONG_CODES = 5;

	private final UserRepository users;

	private final ReactiveMongoTemplate mongo;

	private final DataCipher cipher;

	private final Clock clock;

	/** {@code POST /v1/me/console-2fa/setup}: a new secret (replacing an unconfirmed one); 409 when already on. */
	public Mono<ConsoleTotpSetupResponse> setup(CurrentPrincipal principal) {
		return consoleUser(principal).flatMap(user -> {
			if (Boolean.TRUE.equals(user.consoleTotpEnabled())) {
				return Mono.error(new ApiException(ErrorCode.CONSOLE_2FA_ENABLED));
			}
			String secret = Totp.newSecret();
			return this.users.save(user.withConsoleTotpSecretEnc(this.cipher.encrypt(secret)).withConsoleTotpEnabled(false)
					.withConsoleTotpLastStep(0L))
				.thenReturn(new ConsoleTotpSetupResponse(Totp.otpauthUri(ISSUER, user.email(), secret), secret));
		});
	}

	/** {@code POST /v1/me/console-2fa/enable}: turns it on with a good code from the set-up secret. */
	public Mono<Void> enable(CurrentPrincipal principal, String code) {
		return consoleUser(principal).flatMap(user -> check(user, code))
			.flatMap(user -> this.users.save(user.withConsoleTotpEnabled(true)))
			.then();
	}

	/** {@code POST /v1/me/console-2fa/disable}: turns it off with a good code; nothing to do when off. */
	public Mono<Void> disable(CurrentPrincipal principal, String code) {
		return consoleUser(principal).flatMap(user -> Boolean.TRUE.equals(user.consoleTotpEnabled())
				? check(user, code).flatMap(checked -> this.users.save(clear(checked))).then() : Mono.empty());
	}

	/** Removes the user's 2-step set-up (disable, Theja Admin reset). */
	public static User clear(User user) {
		return user.withConsoleTotpSecretEnc(null).withConsoleTotpEnabled(null).withConsoleTotpLastStep(null);
	}

	/** After a good console email code: stores a pending sign-in and returns its token. */
	Mono<String> start(User user, DeviceInfo device, String inviteToken) {
		String token = Hashes.randomToken();
		return this.mongo.insert(new ConsoleTotpPending(Hashes.sha256(token), user.id(), device, inviteToken, 0,
				this.clock.instant().plus(PENDING_TTL)))
			.thenReturn(token);
	}

	/**
	 * Checks the code for a pending sign-in and claims it (single use). Unknown, expired or used:
	 * 401 {@code /problems/invalid-pending-sign-in}; wrong code: 401 {@code /problems/invalid-totp},
	 * and the 5th wrong code removes the pending sign-in.
	 */
	Mono<ConsoleTotpPending> verify(String token, String code) {
		String id = Hashes.sha256(token);
		Query live = Query.query(Criteria.where("_id").is(id).and("expiresAt").gt(this.clock.instant()));
		return this.mongo.findOne(live, ConsoleTotpPending.class)
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.INVALID_PENDING_SIGN_IN)))
			.flatMap(pending -> this.users.findById(pending.userId())
				.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.INVALID_PENDING_SIGN_IN)))
				.flatMap(user -> check(user, code)
					.onErrorResume(error -> ApiException.is(error, ErrorCode.INVALID_TOTP), error -> wrongCode(pending)
						.then(Mono.error(error))))
				.flatMap(_ -> this.mongo.findAndRemove(Query.query(Criteria.where("_id").is(id)), ConsoleTotpPending.class))
				.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.INVALID_PENDING_SIGN_IN))));
	}

	private Mono<Void> wrongCode(ConsoleTotpPending pending) {
		Query same = Query.query(Criteria.where("_id").is(pending.id()));
		return (pending.attempts() + 1 >= MAX_WRONG_CODES) ? this.mongo.remove(same, ConsoleTotpPending.class).then()
				: this.mongo.updateFirst(same, new Update().inc("attempts", 1), ConsoleTotpPending.class).then();
	}

	/** A good, unused code for the user's secret: saves the step (replay guard); else 401 {@code /problems/invalid-totp}. */
	private Mono<User> check(User user, String code) {
		if (user.consoleTotpSecretEnc() == null) {
			return Mono.error(new ApiException(ErrorCode.INVALID_TOTP));
		}
		Instant now = this.clock.instant();
		long last = (user.consoleTotpLastStep() == null) ? 0 : user.consoleTotpLastStep();
		long step = Totp.matchingStep(this.cipher.decrypt(user.consoleTotpSecretEnc()), code, now, last);
		if (step < 0) {
			return Mono.error(new ApiException(ErrorCode.INVALID_TOTP));
		}
		return this.users.save(user.withConsoleTotpLastStep(step));
	}

	/** The signed-in user, only on a console (WEB) session: else 403 {@code /problems/console-only}. */
	private Mono<User> consoleUser(CurrentPrincipal principal) {
		return this.mongo.findById(principal.deviceId(), Device.class)
			.filter(device -> device.platform() == Platform.WEB)
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.CONSOLE_ONLY, "2-step sign-in is set up from the Business console.")))
			.then(this.users.findById(principal.userId()))
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.ACCOUNT_DISABLED)));
	}

}
