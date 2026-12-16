package app.dual.dual_license_server.auth;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Locale;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.common.ApiProblem;
import app.dual.dual_license_server.common.Hashes;
import app.dual.dual_license_server.common.ratelimit.RateLimiter;

/**
 * Emailed 6-digit sign-in codes. Only an HMAC of each code (keyed with the server pepper and
 * bound to the email) is stored; codes expire after 10 minutes, allow 5 wrong attempts, and
 * work once.
 */
@Service
public class EmailCodeService {

	static final Duration CODE_TTL = Duration.ofMinutes(10);

	static final int MAX_WRONG_ATTEMPTS = 5;

	static final int CODE_SENDS_PER_IP_PER_HOUR = 100;

	private static final Logger log = LoggerFactory.getLogger(EmailCodeService.class);

	private static final SecureRandom RANDOM = new SecureRandom();

	private final OtpCodeRepository codes;

	private final ReactiveMongoTemplate mongo;

	private final EmailSender emailSender;

	private final RateLimiter rateLimiter;

	private final Clock clock;

	private final byte[] pepper;

	public EmailCodeService(OtpCodeRepository codes, ReactiveMongoTemplate mongo, EmailSender emailSender,
			RateLimiter rateLimiter, AuthProperties properties, Environment environment, Clock clock) {
		this.codes = codes;
		this.mongo = mongo;
		this.emailSender = emailSender;
		this.rateLimiter = rateLimiter;
		this.clock = clock;
		this.pepper = pepper(properties, environment);
	}

	/** Lower-cases and trims, so one mailbox always maps to one user. */
	public static String normalize(String email) {
		return email.trim().toLowerCase(Locale.ROOT);
	}

	/**
	 * Sends a new code to {@code email}, replacing any earlier one. Limits: 5 per hour per email,
	 * 100 per hour per IP (loose for carrier NAT). Completes the same way whether or not a user has this email.
	 */
	public Mono<Void> start(String email, String clientIp) {
		String normalized = normalize(email);
		String emailKey = Hashes.sha256(normalized);
		String code = "%06d".formatted(RANDOM.nextInt(1_000_000));
		OtpCode otp = new OtpCode(emailKey, hmac(normalized, code), 0, this.clock.instant().plus(CODE_TTL));
		return this.rateLimiter.check("code-ip:" + clientIp, CODE_SENDS_PER_IP_PER_HOUR, Duration.ofHours(1))
			.then(this.rateLimiter.check("code-email:" + emailKey, 5, Duration.ofHours(1)))
			.then(this.codes.save(otp))
			.then(this.emailSender.sendSignInCode(normalized, code));
	}

	/**
	 * Checks {@code code} for {@code email}. On success the code is deleted and the normalized
	 * email is returned. Errors: 401 {@code /problems/invalid-code} (wrong, unknown or already
	 * used), 401 {@code /problems/code-expired}, 429 {@code /problems/too-many-attempts} (the
	 * code is deleted after 5 wrong attempts).
	 */
	public Mono<String> verify(String email, String code) {
		String normalized = normalize(email);
		String emailKey = Hashes.sha256(normalized);
		Instant now = this.clock.instant();
		return this.codes.findById(emailKey).switchIfEmpty(Mono.error(EmailCodeService::invalidCode)).flatMap(otp -> {
			if (!otp.expiresAt().isAfter(now)) {
				return this.codes.deleteById(emailKey).then(Mono.error(codeExpired()));
			}
			if (otp.attempts() >= MAX_WRONG_ATTEMPTS) {
				return this.codes.deleteById(emailKey).then(Mono.error(tooManyAttempts()));
			}
			String presented = hmac(normalized, code);
			if (MessageDigest.isEqual(presented.getBytes(StandardCharsets.US_ASCII),
					otp.codeHash().getBytes(StandardCharsets.US_ASCII))) {
				// Delete only this exact code: if two requests race, only one signs in.
				Query exact = Query.query(Criteria.where("_id").is(emailKey).and("codeHash").is(otp.codeHash()));
				return this.mongo.findAndRemove(exact, OtpCode.class)
					.switchIfEmpty(Mono.error(EmailCodeService::invalidCode))
					.thenReturn(normalized);
			}
			Query sameCode = Query.query(Criteria.where("_id").is(emailKey).and("codeHash").is(otp.codeHash()));
			return this.mongo.updateFirst(sameCode, new Update().inc("attempts", 1), OtpCode.class)
				.then(Mono.error(invalidCode()));
		});
	}

	String hmac(String normalizedEmail, String code) {
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(new SecretKeySpec(this.pepper, "HmacSHA256"));
			byte[] digest = mac.doFinal((normalizedEmail + "\n" + code).getBytes(StandardCharsets.UTF_8));
			return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException("HmacSHA256 is always available", ex);
		}
	}

	private static byte[] pepper(AuthProperties properties, Environment environment) {
		if (StringUtils.hasText(properties.codePepper())) {
			return properties.codePepper().getBytes(StandardCharsets.UTF_8);
		}
		if (environment.acceptsProfiles(Profiles.of("prod"))) {
			throw new IllegalStateException("APP_AUTH_CODE_PEPPER is required under profile 'prod'");
		}
		log.warn("No app.auth.code-pepper set: using a random one. Codes sent before a restart will not work.");
		byte[] random = new byte[32];
		RANDOM.nextBytes(random);
		return random;
	}

	static RuntimeException invalidCode() {
		return ApiProblem.of(HttpStatus.UNAUTHORIZED, "/problems/invalid-code", "Invalid code",
				"The code is wrong or no longer valid.");
	}

	static RuntimeException codeExpired() {
		return ApiProblem.of(HttpStatus.UNAUTHORIZED, "/problems/code-expired", "Code expired",
				"The code has expired. Request a new one.");
	}

	static RuntimeException tooManyAttempts() {
		return ApiProblem.of(HttpStatus.TOO_MANY_REQUESTS, "/problems/too-many-attempts", "Too many attempts",
				"Too many wrong codes. Request a new one.");
	}

}
