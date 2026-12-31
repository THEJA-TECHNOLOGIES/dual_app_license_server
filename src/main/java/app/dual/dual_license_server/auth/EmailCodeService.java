package app.dual.dual_license_server.auth;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Collection;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.regex.Pattern;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import lombok.extern.slf4j.Slf4j;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.common.Hashes;
import app.dual.dual_license_server.common.TestAccounts;
import app.dual.dual_license_server.common.ratelimit.RateLimitCounter;
import app.dual.dual_license_server.common.ratelimit.RateLimiter;
import app.dual.dual_license_server.auth.dto.request.EmailStartRequest;
import app.dual.dual_license_server.business.MembershipService;
import app.dual.dual_license_server.common.exception.ApiException;
import app.dual.dual_license_server.common.exception.ErrorCode;
import app.dual.dual_license_server.notification.EmailSender;
import app.dual.dual_license_server.user.UserService;

/**
 * Emailed 6-digit sign-in codes. Only an HMAC of each code (keyed with the server pepper and
 * bound to the email) is stored; codes expire after 10 minutes, allow 5 wrong attempts, and
 * work once.
 */
@Service
@Slf4j
public class EmailCodeService {

	static final Duration CODE_TTL = Duration.ofMinutes(10);

	static final int MAX_WRONG_ATTEMPTS = 5;

	static final int CODE_SENDS_PER_IP_PER_HOUR = 100;

	/**
	 * Theja Admin staff codes are stored and HMAC-bound under this prefix plus the email, so a staff
	 * code never works on {@code /v1} and a user code never works for staff.
	 */
	static final String STAFF = "staff:";

	/** Account deletion codes, kept apart from sign-in codes the same way. */
	static final String DELETE = "delete:";

	/** Codes that confirm an Owner's Business deletion request; no other code works for it, nor this one elsewhere. */
	static final String DELETE_BUSINESS = "delete-business:";

    /** Codes that sign in to the website's Manage subscription page, and nothing else. */
    static final String WEB_SUBSCRIPTION = "web-subscription:";

    /** Theja Admin step-up codes: for confirming an action, never for signing in. */
    static final String STAFF_STEP_UP = "staff-step-up:";

    /** The send-limit key prefix of each kind of code, by the prefix its email is hashed with. */
    private static final Map<String, String> SEND_LIMITS = Map.of("", "code-email:", STAFF, "staff-code-email:", DELETE,
            "delete-code-email:", DELETE_BUSINESS, "delete-business-code-email:", STAFF_STEP_UP, "staff-step-up-email:",
            WEB_SUBSCRIPTION, "web-subscription-code-email:");

    private static final SecureRandom RANDOM = new SecureRandom();

    private final OtpCodeRepository codes;

    private final UserService users;

    private final MembershipService memberships;

    private final ReactiveMongoTemplate mongo;

    private final EmailSender emailSender;

    private final RateLimiter rateLimiter;

    private final Clock clock;

    private final byte[] pepper;

    private final boolean logOtpCodes;

    private final TestAccounts testAccounts;

    private final ReviewAccountCodes reviewCodes;

    /**
     * Hand-written (not {@code @RequiredArgsConstructor}) because the pepper is derived here.
     */
    public EmailCodeService(OtpCodeRepository codes, UserService users, MembershipService memberships,
                            ReactiveMongoTemplate mongo, EmailSender emailSender, RateLimiter rateLimiter, AuthProperties properties,
                            Environment environment, Clock clock, TestAccounts testAccounts,
                            ReviewAccountCodes reviewCodes) {
        this.codes = codes;
        this.users = users;
        this.memberships = memberships;
        this.mongo = mongo;
        this.emailSender = emailSender;
        this.rateLimiter = rateLimiter;
        this.clock = clock;
        this.pepper = pepper(properties, environment);
        this.testAccounts = testAccounts;
        this.reviewCodes = reviewCodes;
        this.logOtpCodes = environment.acceptsProfiles(Profiles.of("local | test"));
    }

    /**
     * Lower-cases and trims, so one mailbox always maps to one user.
     */
    public static String normalize(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    private static byte[] pepper(AuthProperties properties, Environment environment) {
        if (StringUtils.hasText(properties.codePepper())) {
            return properties.codePepper().getBytes(StandardCharsets.UTF_8);
        }
        if (environment.acceptsProfiles(Profiles.of("prod | test"))) {
            throw new IllegalStateException("APP_AUTH_CODE_PEPPER is required under profiles 'prod' and 'test'");
        }
        log.warn("No app.auth.code-pepper set: using a random one. Codes sent before a restart will not work.");
        byte[] random = new byte[32];
        RANDOM.nextBytes(random);
        return random;
    }

    /**
     * Stores a new code for the email, replacing any earlier one, with the request's intent, and
     * sends it within the request: the 202 means the code was handed to the email sender. If
     * sending fails the code is deleted and the answer is 503 {@code /problems/email-unavailable},
     * so a failure is never silent. Limits run first (5 per
     * hour per email, 30 for a test address, 100 per hour per IP, loose for carrier NAT), so refused requests count too.
     * Then: {@code SIGN_IN} without a user is 404 {@code /problems/account-not-found} (with an empty
     * {@code invite} when the email has a pending Business invite),
     * {@code SIGN_UP} with a user is 409 {@code /problems/account-exists}; neither stores or sends a code.
     * The store review account ({@link ReviewAccountCodes}, app only) gets the same answers but no email.
     */
    public Mono<Void> start(EmailStartRequest request, String clientIp) {
        String normalized = normalize(request.email());
        return ((request.client() == SignInClient.CONSOLE) ? Mono.just(false) : this.reviewCodes.appliesTo(normalized))
                .flatMap(review -> start(request, normalized, clientIp, review));
    }

    private Mono<Void> start(EmailStartRequest request, String normalized, String clientIp, boolean review) {
        String emailKey = Hashes.sha256(normalized);
        SignInIntent intent = request.intent();
        boolean console = request.client() == SignInClient.CONSOLE;
        Mono<Void> sendCode = Mono.defer(() -> {
            String code = "%06d".formatted(RANDOM.nextInt(1_000_000));
            // For the review account it only remembers the intent: the fixed code is used, and a day leaves time to type it.
            OtpCode otp = new OtpCode(emailKey, hmac(normalized, code), 0,
                    this.clock.instant().plus(review ? Duration.ofDays(1) : CODE_TTL), intent);
            return this.codes.save(otp).then(review ? Mono.empty() : send(normalized, code, emailKey));
        });
        Mono<Void> limits = this.rateLimiter.check("code-ip:" + clientIp, CODE_SENDS_PER_IP_PER_HOUR, Duration.ofHours(1))
                .then(this.rateLimiter.check("code-email:" + emailLimitKey(emailKey, clientIp, review), signInCodesPerHour(normalized), Duration.ofHours(1)));
        if (console) {
            // Console: only Owner, Admin and Billing members (or people invited as one) get a code;
            // everyone else gets the same 403.
            Mono<Void> allowed = (intent == SignInIntent.SIGN_UP) ? this.memberships.consoleJoinCheck(normalized, null)
                    : this.memberships.consoleCheck(normalized);
            return limits.then(allowed).then(sendCode);
        }
        return limits.then(this.users.emailExists(normalized))
                .flatMap(found -> {
                    if (intent == SignInIntent.SIGN_IN && !found) {
                        // The email isn't proven yet, so a pending invite is mentioned without any name, only whether it has one.
                        ApiException notFound = new ApiException(ErrorCode.ACCOUNT_NOT_FOUND);
                        return this.memberships.joinable(normalized)
                                .doOnNext(join -> notFound.with("invite", Map.of("hasName", join.invite().inviteeName() != null)))
                                .then(Mono.error(notFound));
                    }
                    if (intent == SignInIntent.SIGN_UP && found) {
                        // A removed Business member who was invited again joins with the same account.
                        return this.memberships.canRejoin(normalized)
                                .flatMap(rejoin -> rejoin ? sendCode : Mono.error(new ApiException(ErrorCode.ACCOUNT_EXISTS)));
                    }
                    return sendCode;
                });
    }

    /**
     * Checks {@code code} for {@code email}. On success the code is deleted and the normalized
     * email is returned with the intent the code was requested with. Errors: 401 {@code /problems/invalid-code} (wrong, unknown or already
     * used), 401 {@code /problems/code-expired}, 429 {@code /problems/too-many-attempts} (the
     * code is deleted after 5 wrong attempts). {@code beforeUse} gets the intent of a matching code
     * before it is deleted; if it throws, that is the error and the code stays usable.
     */
    public Mono<VerifiedEmail> verify(String email, String code, Consumer<SignInIntent> beforeUse) {
        return verify("", email, code, beforeUse);
    }

    /**
     * As {@link #verify} for an app sign-in, where the store review account uses its fixed code. That one
     * works any number of times; without a sign-up started first it only signs in, never creates a user.
     */
    public Mono<VerifiedEmail> verifyApp(String email, String code, String clientIp, Consumer<SignInIntent> beforeUse) {
        String normalized = normalize(email);
        String emailKey = Hashes.sha256(normalized);
        return this.reviewCodes.appliesTo(normalized)
                .flatMap(review -> !review ? verify(email, code, beforeUse)
                        : this.reviewCodes.check(code, clientIp)
                        .then(this.codes.findById(emailKey))
                        .filter(started -> started.expiresAt().isAfter(this.clock.instant()))
                        .map(OtpCode::intentOrSignIn)
                        .defaultIfEmpty(SignInIntent.SIGN_IN)
                        .doOnNext(beforeUse)
                        .flatMap(intent -> this.codes.deleteById(emailKey).thenReturn(new VerifiedEmail(normalized, intent))));
    }

    /**
     * Theja Admin staff: sends a code (same limits, storage, pepper and email as users, under
     * {@link #STAFF}) only when {@code eligible} is true; always completes empty, so the answer
     * never shows who is staff. A failed send is only logged, for the same reason.
     */
    public Mono<Void> startStaff(String email, String clientIp, Mono<Boolean> eligible) {
        String normalized = normalize(email);
        String emailKey = Hashes.sha256(STAFF + normalized);
        return this.rateLimiter.check("staff-code-ip:" + clientIp, CODE_SENDS_PER_IP_PER_HOUR, Duration.ofHours(1))
                .then(this.rateLimiter.check("staff-code-email:" + emailKey, signInCodesPerHour(normalized), Duration.ofHours(1)))
                .then(eligible)
                .filter(Boolean::booleanValue)
                .flatMap(_ -> {
                    String code = "%06d".formatted(RANDOM.nextInt(1_000_000));
                    OtpCode otp = new OtpCode(emailKey, hmac(STAFF + normalized, code), 0, this.clock.instant().plus(CODE_TTL),
                            SignInIntent.SIGN_IN);
                    return this.codes.save(otp).then(send(normalized, code, emailKey)).onErrorResume(
                            error -> ApiException.is(error, ErrorCode.EMAIL_UNAVAILABLE), _ -> Mono.empty());
                });
    }

    /**
     * Account deletion: sends a code for the signed-in user's email under {@link #DELETE} (same
     * lifetime, tries and limits as sign-in codes); a failed send is 503
     * {@code /problems/email-unavailable}. The store review account uses its fixed code, so nothing is sent.
     */
    public Mono<Void> startDeletion(String email, String clientIp) {
        String normalized = normalize(email);
        return this.reviewCodes.appliesTo(normalized)
                .flatMap(review -> !review ? startDeletion(email, clientIp, Mono.just(true))
                        : this.rateLimiter.check("delete-code-ip:" + clientIp, CODE_SENDS_PER_IP_PER_HOUR, Duration.ofHours(1))
                        .then(this.rateLimiter.check("delete-code-email:"
                                + emailLimitKey(Hashes.sha256(DELETE + normalized), clientIp, true), 5, Duration.ofHours(1))));
    }

    /**
     * As above for someone not signed in. The limits always count. When {@code known} is false a
     * code is stored but never sent, so wrong tries get the same answers as for a real account.
     */
    public Mono<Void> startDeletion(String email, String clientIp, Mono<Boolean> known) {
        String normalized = normalize(email);
        String emailKey = Hashes.sha256(DELETE + normalized);
        return this.rateLimiter.check("delete-code-ip:" + clientIp, CODE_SENDS_PER_IP_PER_HOUR, Duration.ofHours(1))
                .then(this.rateLimiter.check("delete-code-email:" + emailKey, 5, Duration.ofHours(1)))
                .then(known)
                .flatMap(send -> {
                    String code = "%06d".formatted(RANDOM.nextInt(1_000_000));
                    OtpCode otp = new OtpCode(emailKey, hmac(DELETE + normalized, code), 0, this.clock.instant().plus(CODE_TTL),
                            SignInIntent.SIGN_IN);
                    return this.codes.save(otp).then(send ? send(normalized, code, emailKey) : Mono.empty());
                });
    }

    /**
     * Checks the signed-in user's account deletion code; the store review account's is its fixed code.
     */
    public Mono<Void> verifyDeletion(String email, String code, String clientIp) {
        return this.reviewCodes.appliesTo(normalize(email))
                .flatMap(review -> review ? this.reviewCodes.check(code, clientIp) : verifyDeletion(email, code));
    }

    /**
     * Checks an account deletion code like {@link #verify}.
     */
    public Mono<Void> verifyDeletion(String email, String code) {
        return verify(DELETE, email, code, _ -> {
        }).then();
    }

    /**
     * Website Manage subscription: like {@link #startDeletion(String, String, Mono)}, under
     * {@link #WEB_SUBSCRIPTION}. The store review account gets a normal emailed code here.
     */
    public Mono<Void> startWebSubscription(String email, String clientIp, Mono<Boolean> known) {
        String normalized = normalize(email);
        String emailKey = Hashes.sha256(WEB_SUBSCRIPTION + normalized);
        return this.rateLimiter.check("web-subscription-code-ip:" + clientIp, CODE_SENDS_PER_IP_PER_HOUR, Duration.ofHours(1))
                .then(this.rateLimiter.check("web-subscription-code-email:" + emailKey, 5, Duration.ofHours(1)))
                .then(known)
                .flatMap(send -> {
                    String code = "%06d".formatted(RANDOM.nextInt(1_000_000));
                    OtpCode otp = new OtpCode(emailKey, hmac(WEB_SUBSCRIPTION + normalized, code), 0,
                            this.clock.instant().plus(CODE_TTL), SignInIntent.SIGN_IN);
                    return this.codes.save(otp).then(send ? send(normalized, code, emailKey) : Mono.empty());
                });
    }

    /**
     * Checks a Manage subscription code like {@link #verify}.
     */
    public Mono<Void> verifyWebSubscription(String email, String code) {
        return verify(WEB_SUBSCRIPTION, email, code, _ -> {
        }).then();
    }

    /**
     * Business deletion request: sends the Owner a code under {@link #DELETE_BUSINESS} (same
     * lifetime, tries and limits as account deletion); a failed send is 503
     * {@code /problems/email-unavailable}.
     */
    public Mono<Void> startBusinessDeletion(String email, String businessName, String clientIp) {
        String normalized = normalize(email);
        String emailKey = Hashes.sha256(DELETE_BUSINESS + normalized);
        return this.rateLimiter.check("delete-business-code-ip:" + clientIp, CODE_SENDS_PER_IP_PER_HOUR, Duration.ofHours(1))
                .then(this.rateLimiter.check("delete-business-code-email:" + emailKey, 5, Duration.ofHours(1)))
                .then(Mono.defer(() -> {
                    String code = "%06d".formatted(RANDOM.nextInt(1_000_000));
                    OtpCode otp = new OtpCode(emailKey, hmac(DELETE_BUSINESS + normalized, code), 0,
                            this.clock.instant().plus(CODE_TTL), SignInIntent.SIGN_IN);
                    return this.codes.save(otp).then(send(normalized, code, emailKey,
                            this.emailSender.sendBusinessDeletionCode(normalized, businessName, code)));
                }));
    }

    /**
     * Checks a Business deletion code like {@link #verify}.
     */
    public Mono<Void> verifyBusinessDeletion(String email, String code) {
        return verify(DELETE_BUSINESS, email, code, _ -> {
        }).then();
    }

    /**
     * Checks a staff code like {@link #verify}; returns the normalized email.
     */
    public Mono<String> verifyStaff(String email, String code) {
        return verify(STAFF, email, code, _ -> {
        }).map(VerifiedEmail::email);
    }

    /**
     * Theja Admin step-up for the signed-in staff member {@code email}: a code like the sign-in ones,
     * under {@link #STAFF_STEP_UP}; 5 per hour. A failed send is 503 {@code /problems/email-unavailable}.
     */
    public Mono<Void> startStepUp(String email, String name) {
        String normalized = normalize(email);
        String emailKey = Hashes.sha256(STAFF_STEP_UP + normalized);
        return this.rateLimiter.check("staff-step-up-email:" + emailKey, 5, Duration.ofHours(1))
                .then(Mono.defer(() -> {
                    String code = "%06d".formatted(RANDOM.nextInt(1_000_000));
                    OtpCode otp = new OtpCode(emailKey, hmac(STAFF_STEP_UP + normalized, code), 0,
                            this.clock.instant().plus(CODE_TTL), SignInIntent.SIGN_IN);
                    return this.codes.save(otp)
                            .then(send(normalized, code, emailKey, this.emailSender.sendStaffStepUpCode(normalized, name, code)));
                }));
    }

    /**
     * Checks a step-up code like {@link #verify}; returns the normalized email.
     */
    public Mono<String> verifyStepUp(String email, String code) {
        return verify(STAFF_STEP_UP, email, code, _ -> {
        }).map(VerifiedEmail::email);
    }

    private Mono<VerifiedEmail> verify(String purpose, String email, String code, Consumer<SignInIntent> beforeUse) {
        String normalized = normalize(email);
        String emailKey = Hashes.sha256(purpose + normalized);
        Instant now = this.clock.instant();
        return this.codes.findById(emailKey).switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.INVALID_CODE))).flatMap(otp -> {
            if (!otp.expiresAt().isAfter(now)) {
                return this.codes.deleteById(emailKey).then(Mono.error(new ApiException(ErrorCode.CODE_EXPIRED)));
            }
            if (otp.attempts() >= MAX_WRONG_ATTEMPTS) {
                return this.codes.deleteById(emailKey).then(Mono.error(new ApiException(ErrorCode.TOO_MANY_ATTEMPTS)));
            }
            String presented = hmac(purpose + normalized, code);
            if (MessageDigest.isEqual(presented.getBytes(StandardCharsets.US_ASCII),
                    otp.codeHash().getBytes(StandardCharsets.US_ASCII))) {
                beforeUse.accept(otp.intentOrSignIn());
                // Delete only this exact code: if two requests race, only one signs in.
                Query exact = Query.query(Criteria.where("_id").is(emailKey).and("codeHash").is(otp.codeHash()));
                return this.mongo.findAndRemove(exact, OtpCode.class)
                        .switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.INVALID_CODE)))
                        .thenReturn(new VerifiedEmail(normalized, otp.intentOrSignIn()));
            }
            Query sameCode = Query.query(Criteria.where("_id").is(emailKey).and("codeHash").is(otp.codeHash()));
            return this.mongo.updateFirst(sameCode, new Update().inc("attempts", 1), OtpCode.class)
                    .then(Mono.error(new ApiException(ErrorCode.INVALID_CODE)));
        });
    }

    /**
     * Test-account reset: deletes the pending codes and per-email send limits of {@code emails}, every kind.
     */
    public Mono<Void> forget(Collection<String> emails) {
        return Flux.fromIterable(emails)
                .concatMap(email -> Flux.fromIterable(SEND_LIMITS.entrySet()).concatMap(kind -> {
                    String emailKey = Hashes.sha256(kind.getKey() + normalize(email));
                    Query limits = Query.query(Criteria.where("_id").regex("^" + Pattern.quote(kind.getValue() + emailKey + ":")));
                    return this.codes.deleteById(emailKey).then(this.mongo.remove(limits, RateLimitCounter.class));
                }))
                .then();
    }

    String hmac(String normalizedEmail, String code) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(this.pepper, "HmacSHA256"));
            byte[] digest = mac.doFinal((normalizedEmail + "\n" + code).getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("HmacSHA256 is always available", ex);
        }
    }

    /** Per email, but for the review account per email and IP, so a stranger asking for codes can't lock the reviewer out. */
    private static String emailLimitKey(String emailKey, String clientIp, boolean review) {
        return review ? emailKey + ":" + clientIp : emailKey;
    }

    /** Sign-in codes one address may ask for per hour: 5, or 30 for a test address ({@link TestAccounts}). */
    private int signInCodesPerHour(String normalizedEmail) {
        return this.testAccounts.isTest(normalizedEmail) ? 30 : 5;
    }

    private Mono<Void> send(String email, String code, String emailKey) {
        return send(email, code, emailKey, this.emailSender.sendSignInCode(email, code));
    }

    private Mono<Void> send(String email, String code, String emailKey, Mono<Void> sending) {
        if (this.logOtpCodes || this.testAccounts.isTest(email)) {
            log.info("[OTP] (local/test) email={}, code={}", email, code);
        }
        return
        sending
                .onErrorResume(error -> {
				// Never log the code or the address in prod; the error type is enough to investigate.
				log.warn("Sign-in code email failed: {}", error.getClass().getName(), error);
                return this.codes.deleteById(emailKey).onErrorComplete()
                .then(Mono.error(new ApiException(ErrorCode.EMAIL_UNAVAILABLE)));
			});
    }

}
