package app.dual.dual_license_server.auth;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.common.security.DataCipher;
import app.dual.dual_license_server.user.Identity;
import app.dual.dual_license_server.user.Identity.Provider;
import app.dual.dual_license_server.user.SignInIdentity;

/**
 * Keeps the Apple refresh token of users who sign in with Apple (encrypted, on their
 * {@link Identity}) and revokes it when the user is deleted, as Apple asks of apps with account
 * deletion. Nothing here ever fails a sign-in or a deletion; while {@link AppleProperties} is off,
 * Apple is never called.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AppleTokenService {

	static final Duration GIVE_UP_AFTER = Duration.ofDays(7);

	private final AppleAuthClient apple;

	private final AuthProperties authProperties;

	private final DataCipher cipher;

	private final ReactiveMongoTemplate mongo;

	private final Clock clock;

	/** After a sign-in with Apple: swaps the app's authorization code for a refresh token and keeps it. */
	public Mono<Void> saveAtSignIn(SignInIdentity identity, String authorizationCode) {
		if (identity.provider() != Provider.APPLE || identity.clientId() == null || off(authorizationCode)) {
			return Mono.empty();
		}
		return this.apple.exchange(authorizationCode, identity.clientId())
			.flatMap(tokens -> save(Criteria.where("subject").is(identity.subject()), tokens, identity.clientId()))
			.onErrorResume(AppleTokenService::notSaved);
	}

	/** Whether {@link #saveBeforeDeletion} would use a code: a user of Sign in with Apple with no token kept. */
	public Mono<Boolean> needsAuthorization(String userId) {
		if (!this.apple.enabled()) {
			return Mono.just(false);
		}
		return this.mongo.exists(Query.query(Criteria.where("userId").is(userId).and("provider").is(Provider.APPLE)
			.and("appleRefreshTokenEnc").isNull()), Identity.class);
	}

	/**
	 * Before a user deletes their account: the same for someone who last signed in before tokens were
	 * kept. There is no ID token to name the client, so each accepted one is tried; Apple refuses a
	 * code issued to another client.
	 */
	public Mono<Void> saveBeforeDeletion(String userId, String authorizationCode) {
		if (off(authorizationCode)) {
			return Mono.empty();
		}
		Criteria ofUser = Criteria.where("userId").is(userId);
		return needsAuthorization(userId)
			.filter(Boolean::booleanValue)
			.flatMapMany(_ -> Flux.fromIterable(this.authProperties.apple().audiences()))
			.concatMap(clientId -> this.apple.exchange(authorizationCode, clientId)
				.flatMap(tokens -> save(ofUser, tokens, clientId).thenReturn(true))
				.onErrorResume(error -> notSaved(error).thenReturn(false)))
			.takeUntil(Boolean::booleanValue)
			.then()
			.onErrorResume(AppleTokenService::notSaved);
	}

	/** Only onto the identity of the Apple user the code belongs to. */
	private Mono<Void> save(Criteria owner, AppleAuthClient.Tokens tokens, String clientId) {
		Query query = Query.query(new Criteria().andOperator(owner, Criteria.where("provider").is(Provider.APPLE),
				Criteria.where("subject").is(tokens.subject())));
		Update update = new Update().set("appleRefreshTokenEnc", this.cipher.encrypt(tokens.refreshToken()))
			.set("appleClientId", clientId);
		return this.mongo.updateFirst(query, update, Identity.class).flatMap(result -> (result.getMatchedCount() == 1) ? Mono.empty()
				: Mono.error(new IllegalStateException("the authorization code belongs to another Apple user")));
	}

	/**
	 * Copies the users' Apple tokens to {@link AppleRevocation}. Call it before their identities are
	 * removed, in the same transaction if there is one, then {@link #revokeQueued} once that is done.
	 */
	public Mono<Void> queueRevocations(Collection<String> userIds) {
		Query withToken = Query.query(Criteria.where("userId").in(userIds).and("appleRefreshTokenEnc").ne(null));
		return this.mongo.find(withToken, Identity.class)
			.concatMap(identity -> this.mongo.save(new AppleRevocation(identity.id(), identity.userId(), identity.appleClientId(),
					identity.appleRefreshTokenEnc(), this.clock.instant())))
			.then();
	}

	/** Revokes these users' queued tokens now; one that fails stays queued for {@link #retryRevocations}. */
	public Mono<Void> revokeQueued(Collection<String> userIds) {
		return this.mongo.find(Query.query(Criteria.where("userId").in(userIds)), AppleRevocation.class)
			.concatMap(this::revoke)
			.then()
			.onErrorResume(error -> {
				log.warn("Could not read the queued Apple tokens; trying again hourly: {}", reason(error));
				return Mono.empty();
			});
	}

	/** Hourly: tries the queued tokens again and drops those older than {@link #GIVE_UP_AFTER}. */
	public Mono<Void> retryRevocations() {
		Instant tooOld = this.clock.instant().minus(GIVE_UP_AFTER);
		return this.mongo.find(new Query().with(Sort.by("createdAt")), AppleRevocation.class)
			.concatMap(queued -> {
				if (queued.createdAt().isBefore(tooOld)) {
					log.warn("Giving up revoking the Apple token of deleted user {}", queued.userId());
					return this.mongo.remove(queued).then();
				}
				return revoke(queued);
			})
			.then();
	}

	private Mono<Void> revoke(AppleRevocation queued) {
		if (!this.apple.enabled()) {
			return Mono.empty();
		}
		return Mono.fromCallable(() -> this.cipher.decrypt(queued.refreshTokenEnc()))
			.flatMap(token -> this.apple.revoke(token, queued.clientId()))
			.then(Mono.defer(() -> this.mongo.remove(queued)))
			.then()
			.onErrorResume(error -> {
				log.warn("Could not revoke the Apple token of deleted user {}; trying again hourly: {}", queued.userId(), reason(error));
				return Mono.empty();
			});
	}

	private boolean off(String authorizationCode) {
		return !this.apple.enabled() || !StringUtils.hasText(authorizationCode);
	}

	private static Mono<Void> notSaved(Throwable error) {
		log.warn("Could not get an Apple refresh token: {}", reason(error));
		return Mono.empty();
	}

	/** Our own messages carry no secrets; of any other error only the type is logged. */
	private static String reason(Throwable error) {
		return (error instanceof IllegalStateException) ? error.getMessage() : error.getClass().getSimpleName();
	}

}
