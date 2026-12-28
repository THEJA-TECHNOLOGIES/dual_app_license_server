package app.dual.dual_license_server.license;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.ECDSASigner;
import lombok.extern.slf4j.Slf4j;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.auth.SignInBudget;
import app.dual.dual_license_server.billing.PlanCatalog;
import app.dual.dual_license_server.billing.SubscriptionService;
import app.dual.dual_license_server.business.Business;
import app.dual.dual_license_server.business.MembershipService;
import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.common.exception.ApiException;
import app.dual.dual_license_server.common.exception.ErrorCode;
import app.dual.dual_license_server.common.ratelimit.RateLimiter;
import app.dual.dual_license_server.common.security.JwtProperties;
import app.dual.dual_license_server.common.security.SigningKeys;
import app.dual.dual_license_server.device.DeviceService;
import app.dual.dual_license_server.license.dto.response.LicenseResponse;
import app.dual.dual_license_server.license.dto.response.LimitsResponse;
import app.dual.dual_license_server.license.mapper.LicenseMapper;
import app.dual.dual_license_server.user.User;
import app.dual.dual_license_server.user.UserService;

/**
 * Issues license tokens the apps verify offline, and publishes the key that verifies them. Uses
 * the access-token signing key and {@code kid}; signing is CPU-only, so it runs inline.
 */
@Slf4j
@Service
public class LicenseService {

	/** Header {@code typ} of licenses; the access-token decoder refuses it. */
	public static final JOSEObjectType LICENSE_TYPE = new JOSEObjectType("license+jwt");

	private final SigningKeys keys;

	private final ECDSASigner signer;

	private final JwtProperties jwt;

	private final LicenseProperties properties;

	private final PlanCatalog plans;

	private final UserService users;

	private final LicenseRepository licenses;

	private final LicenseMapper mapper;

	private final RateLimiter rateLimiter;

	private final DeviceService devices;

	private final MembershipService memberships;

	private final SubscriptionService subscriptions;

	private final Clock clock;

	/** Hand-written (not {@code @RequiredArgsConstructor}) because the signer is built here from the shared key. */
	public LicenseService(SigningKeys keys, JwtProperties jwt, LicenseProperties properties, PlanCatalog plans,
			UserService users, LicenseRepository licenses, LicenseMapper mapper, RateLimiter rateLimiter,
			DeviceService devices, MembershipService memberships, SubscriptionService subscriptions, Clock clock)
			throws JOSEException {
		this.keys = keys;
		this.signer = new ECDSASigner(keys.privateKey());
		this.jwt = jwt;
		this.properties = properties;
		this.plans = plans;
		this.users = users;
		this.licenses = licenses;
		this.mapper = mapper;
		this.rateLimiter = rateLimiter;
		this.devices = devices;
		this.memberships = memberships;
		this.subscriptions = subscriptions;
		this.clock = clock;
	}

	/**
	 * {@code POST /v1/licenses}: a license for this user and device with the user's current plan
	 * and edition from the database (a member's plan is their Business's). Saved for audit. 429
	 * after 60 per hour per device; 403 {@code /problems/no-license-for-web} for a console (WEB) session
	 * and {@code /problems/no-seat} for a member without a seat ({@code /problems/console-only} for Billing).
	 * A Business member's license also carries {@code pol} (lock required, allowed types).
	 */
	public Mono<LicenseResponse> issue(String userId, String deviceId) {
		log.info("Issuing license: userId={}, deviceId={}", userId, deviceId);
		SignInBudget budget = SignInBudget.LICENSE;
		return this.rateLimiter.check(budget.keyPrefix + deviceId, budget.perHour, SignInBudget.WINDOW)
			.then(this.devices.isWeb(deviceId))
			.flatMap(web -> web ? Mono.<User>error(new ApiException(ErrorCode.NO_LICENSE_FOR_WEB)) : this.users.findById(userId))
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.UNAUTHORIZED)))
			.flatMap(user -> this.memberships.check(user).flatMap(MembershipService::requireSeat).thenReturn(user))
			.flatMap(user -> {
				// Read once, in whole seconds, so the token's iat, exp and grace agree with each other and the response.
				Instant now = this.clock.instant().truncatedTo(ChronoUnit.SECONDS);
				return Mono.zip(
					this.memberships.policy(user.id()).map(Optional::of).defaultIfEmpty(Optional.empty()),
					this.subscriptions.activePeriodEnd(user, now).map(Optional::of).defaultIfEmpty(Optional.empty()))
				.flatMap(tuple -> {
					Optional<Business.Policy> policy = tuple.getT1();
					Optional<Instant> periodEnd = tuple.getT2();
					Instant expiresAt = periodEnd
						.map(end -> end.truncatedTo(ChronoUnit.SECONDS))
						.filter(end -> end.isAfter(now))
						.orElseGet(() -> now.plus(this.properties.validFor()));
					Instant graceUntil = expiresAt.plus(this.properties.grace());
					LimitsResponse limits = this.mapper.toLimits(this.plans.limits(user.planCode()));
					String jti = Ids.newId();
					String token = sign(user, deviceId, limits, policy.orElse(null), jti, now, expiresAt, graceUntil);
					License record = new License(jti, userId, deviceId, user.planCode(), now, expiresAt, null);
					return this.licenses.insert(record)
						.thenReturn(new LicenseResponse(token, this.plans.canonicalCode(user.planCode()), limits, expiresAt, graceUntil, now));
				});
			});
	}

	/** The {@code pol} claim of a Business member's license; Personal licenses have none. */
	private static Map<String, Object> pol(Business.Policy policy) {
		Map<String, Object> pol = new LinkedHashMap<>();
		pol.put("requireLock", policy.requireLock());
		pol.put("allowedTypes", policy.allowedTypes().stream().map(Enum::name).sorted().toList());
		return pol;
	}

	/** {@code GET /.well-known/jwks.json}: the public half of the signing key (never {@code d}). */
	public Map<String, Object> jwks() {
		return Map.of("keys", List.of(this.keys.publicJwk().toJSONObject()));
	}

	private String sign(User user, String deviceId, LimitsResponse limits, Business.Policy policy, String jti, Instant now,
			Instant expiresAt, Instant graceUntil) {
		Map<String, Object> lim = new LinkedHashMap<>();
		lim.put("linkedAccounts", limits.linkedAccounts());
		lim.put("devices", limits.devices());
		lim.put("desktop", limits.desktop());
		lim.put("sync", limits.sync());
		lim.put("loginSync", limits.loginSync());
		JWTClaimsSet claims = new JWTClaimsSet.Builder().issuer(this.jwt.issuer())
			.subject(user.id())
			.claim("did", deviceId)
			.claim("ed", (user.edition() != null) ? user.edition().name() : null)
			.claim("plan", this.plans.canonicalCode(user.planCode()))
			.claim("lim", lim)
			.claim("pol", (policy == null) ? null : pol(policy))
			.issueTime(Date.from(now))
			.expirationTime(Date.from(expiresAt))
			.claim("grace", graceUntil.getEpochSecond())
			.jwtID(jti)
			.build();
		JWSHeader header = new JWSHeader.Builder(JWSAlgorithm.ES256).keyID(this.keys.keyId()).type(LICENSE_TYPE).build();
		SignedJWT license = new SignedJWT(header, claims);
		try {
			license.sign(this.signer);
		}
		catch (JOSEException ex) {
			throw new IllegalStateException("Cannot sign license", ex);
		}
		return license.serialize();
	}

}
