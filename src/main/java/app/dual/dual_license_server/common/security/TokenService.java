package app.dual.dual_license_server.common.security;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.common.Hashes;
import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.user.User.Edition;
import app.dual.dual_license_server.common.exception.ApiException;
import app.dual.dual_license_server.common.exception.ErrorCode;

/**
 * Issues ES256 access tokens and manages refresh tokens: create, rotate with reuse
 * detection, and revoke. Signing is CPU-only (no I/O), so it runs inline.
 */
@Service
public class TokenService {

	static final Duration ACCESS_TOKEN_TTL = Duration.ofMinutes(15);

	static final Duration REFRESH_TOKEN_TTL = Duration.ofDays(60);

	/** {@code aud} of user access tokens; Theja Admin tokens carry {@code admin} and are refused on {@code /v1}. */
	public static final String APP_AUDIENCE = "app";

	private final SigningKeys keys;

	private final ECDSASigner signer;

	private final JwtProperties properties;

	private final RefreshTokenRepository refreshTokens;

	private final ReactiveMongoTemplate mongo;

	private final Clock clock;

	private final ApplicationEventPublisher events;

	public TokenService(SigningKeys keys, JwtProperties properties, RefreshTokenRepository refreshTokens,
			ReactiveMongoTemplate mongo, Clock clock, ApplicationEventPublisher events) throws JOSEException {
		this.keys = keys;
		this.signer = new ECDSASigner(keys.privateKey());
		this.properties = properties;
		this.refreshTokens = refreshTokens;
		this.mongo = mongo;
		this.clock = clock;
		this.events = events;
	}

	/** Access token: claims {@code iss aud sub did plan iat exp jti}, header {@code kid}, 15 minutes. */
	public AccessToken issueAccessToken(String userId, String deviceId, String planCode, Edition edition) {
		return issueAccessToken(userId, deviceId, planCode, edition, null, null);
	}

	/** As above, plus {@code biz} (Business id) and {@code brole} (Business role) for members; null ones are left out. */
	public AccessToken issueAccessToken(String userId, String deviceId, String planCode, Edition edition, String businessId,
			String businessRole) {
		Instant now = this.clock.instant();
		Instant expiresAt = now.plus(ACCESS_TOKEN_TTL);
		JWTClaimsSet claims = new JWTClaimsSet.Builder().issuer(this.properties.issuer())
			.audience(APP_AUDIENCE)
			.subject(userId)
			.claim("did", deviceId)
			.claim("plan", planCode)
			.claim("ed", (edition != null) ? edition.name() : null)
			.claim("biz", businessId)
			.claim("brole", businessRole)
			.issueTime(Date.from(now))
			.expirationTime(Date.from(expiresAt))
			.jwtID(Ids.newId())
			.build();
		JWSHeader header = new JWSHeader.Builder(JWSAlgorithm.ES256).keyID(this.keys.keyId())
			.type(JOSEObjectType.JWT)
			.build();
		SignedJWT jwt = new SignedJWT(header, claims);
		try {
			jwt.sign(this.signer);
		}
		catch (JOSEException ex) {
			throw new IllegalStateException("Cannot sign access token", ex);
		}
		return new AccessToken(jwt.serialize(), expiresAt);
	}

	/** First refresh token of a new sign-in on a device (a new family). */
	public Mono<IssuedRefreshToken> startFamily(String userId, String deviceId) {
		return create(userId, deviceId, Ids.newId());
	}

	/** The user a refresh token belongs to, without using it; empty if the token is unknown. */
	/** The stored refresh token for {@code value}, even if used, revoked or expired; empty if unknown. */
	public Mono<RefreshToken> find(String value) {
		return this.refreshTokens.findByTokenHash(Hashes.sha256(value));
	}

	public Mono<String> ownerOf(String value) {
		return this.refreshTokens.findByTokenHash(Hashes.sha256(value)).map(RefreshToken::userId);
	}

	/**
	 * Retires {@code value} and returns a replacement in the same family. An unknown or expired
	 * token errors with {@link ErrorCode#INVALID_REFRESH_TOKEN}. A token that was already used or
	 * revoked revokes its whole family and errors with {@link ErrorCode#TOKEN_REUSED}.
	 */
	public Mono<RefreshRotation> rotate(String value) {
		Instant now = this.clock.instant();
		return this.refreshTokens.findByTokenHash(Hashes.sha256(value))
			.switchIfEmpty(Mono.error(() -> new ApiException(ErrorCode.INVALID_REFRESH_TOKEN)))
			.flatMap(token -> {
				if (token.usedAt() != null || token.revokedAt() != null) {
					return revokeReused(token).then(Mono.error(new ApiException(ErrorCode.TOKEN_REUSED)));
				}
				if (!token.expiresAt().isAfter(now)) {
					return Mono.error(new ApiException(ErrorCode.INVALID_REFRESH_TOKEN));
				}
				return markUsed(token, now)
					// Lost a race with another request presenting the same token: treat as reuse.
					.switchIfEmpty(revokeReused(token).then(Mono.error(new ApiException(ErrorCode.TOKEN_REUSED))))
					.flatMap(used -> create(used.userId(), used.deviceId(), used.familyId()))
					.map(next -> new RefreshRotation(token.userId(), token.deviceId(), next));
			});
	}

	/** Revokes every live refresh token of a device (sign-out, device removal). */
	public Mono<Void> revokeDevice(String deviceId) {
		return revokeWhere(Criteria.where("deviceId").is(deviceId));
	}

	public Mono<Void> revokeFamily(String familyId) {
		return revokeWhere(Criteria.where("familyId").is(familyId));
	}

	/**
	 * Reuse: revokes the family and, only if that revoked live tokens (not a token already
	 * revoked by sign-out or removal), publishes {@link SignedOutForSafetyEvent}.
	 */
	private Mono<Void> revokeReused(RefreshToken token) {
		Instant now = this.clock.instant();
		Query live = Query.query(Criteria.where("familyId").is(token.familyId()).and("revokedAt").isNull());
		return this.mongo.updateMulti(live, new Update().set("revokedAt", now), RefreshToken.class)
			.filter(result -> result.getModifiedCount() > 0)
			.doOnNext(_ -> this.events.publishEvent(new SignedOutForSafetyEvent(token.userId(), token.deviceId(), now)))
			.then();
	}

	private Mono<IssuedRefreshToken> create(String userId, String deviceId, String familyId) {
		Instant now = this.clock.instant();
		String value = Hashes.randomToken();
		RefreshToken token = RefreshToken.builder()
			.id(Ids.newId())
			.userId(userId)
			.deviceId(deviceId)
			.familyId(familyId)
			.tokenHash(Hashes.sha256(value))
			.createdAt(now)
			.expiresAt(now.plus(REFRESH_TOKEN_TTL))
			.build();
		return this.refreshTokens.insert(token).map(saved -> new IssuedRefreshToken(value, familyId, saved.expiresAt()));
	}

	/** Sets {@code usedAt} only if the token is still unused and not revoked (atomic). */
	private Mono<RefreshToken> markUsed(RefreshToken token, Instant now) {
		Query unused = Query.query(Criteria.where("_id").is(token.id()).and("usedAt").isNull().and("revokedAt").isNull());
		return this.mongo.findAndModify(unused, new Update().set("usedAt", now),
				FindAndModifyOptions.options().returnNew(true), RefreshToken.class);
	}

	private Mono<Void> revokeWhere(Criteria criteria) {
		Query live = Query.query(criteria.and("revokedAt").isNull());
		return this.mongo.updateMulti(live, new Update().set("revokedAt", this.clock.instant()), RefreshToken.class).then();
	}

}
