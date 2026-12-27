package app.dual.dual_license_server.billing;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.Set;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.MissingNode;

import app.dual.dual_license_server.common.Hashes;
import app.dual.dual_license_server.common.exception.ApiException;
import app.dual.dual_license_server.common.exception.ErrorCode;

/**
 * {@code POST /v1/webhooks/revenuecat}: the {@code Authorization} header must equal the configured
 * value (constant time; 401 and nothing stored otherwise); the event is stored once by its id,
 * then TEST and (unless allowed) SANDBOX events stop there; otherwise each user it names is
 * refreshed from RevenueCat. After a good header the answer is always 200; errors are saved on
 * the stored event.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RevenueCatWebhookService {

	/** RevenueCat's anonymous app user ids (never our users). */
	private static final String ANONYMOUS = "$RCAnonymousID";

	private final RevenueCatProperties properties;

	private final ReactiveMongoTemplate mongo;

	private final SubscriptionService subscriptions;

	private final JsonMapper json;

	private final Clock clock;

	public Mono<Void> receive(String authorization, byte[] body) {
		log.info("RevenueCat webhook received: hasAuth={}", authorization != null);
		if (!authorized(authorization)) {
			log.warn("RevenueCat webhook rejected: invalid Authorization header");
			return Mono.error(new ApiException(ErrorCode.UNAUTHORIZED));
		}
		JsonNode event = parse(body).path("event");
		String payload = new String(body, StandardCharsets.UTF_8);
		String eventId = event.path("id").asString("");
		String id = StringUtils.hasText(eventId) ? eventId : "sha256:" + Hashes.sha256(payload);
		String type = event.path("type").asString("");
		String environment = event.path("environment").asString("");
		log.info("RevenueCat webhook parsed: id={}, type={}, env={}, appUserId={}", id, type, environment,
				event.path("app_user_id").asString(""));
		BillingEvent stored = new BillingEvent(id, Subscription.Source.REVENUECAT, type, payload, this.clock.instant(), null, null, null);
		Query byId = Query.query(Criteria.where("_id").is(id));
		return this.mongo.insert(stored)
			.flatMap(_ -> process(id, type, event)
				.then(this.mongo.updateFirst(byId, new Update().set("processedAt", this.clock.instant()), BillingEvent.class))
				.doOnSuccess(_ -> log.info("RevenueCat webhook processed: id={}, type={}", id, type))
				.onErrorResume(error -> {
					log.error("RevenueCat webhook event {} ({}) failed: {}", id, type, error.getMessage(), error);
					return this.mongo.updateFirst(byId, new Update().set("error", describe(error)), BillingEvent.class);
				}))
			.then()
			.onErrorResume(DuplicateKeyException.class, _ -> {
				log.info("RevenueCat webhook duplicate ignored: id={}, type={}", id, type);
				return Mono.empty();
			});
	}

	private Mono<Void> process(String id, String type, JsonNode event) {
		if ("TEST".equals(type)) {
			log.info("RevenueCat webhook skipped: id={}, reason=TEST_EVENT", id);
			return Mono.empty();
		}
		if ("SANDBOX".equals(event.path("environment").asString("")) && !this.properties.allowSandbox()) {
			log.info("RevenueCat webhook skipped: id={}, type={}, reason=SANDBOX_DISABLED", id, type);
			return Mono.empty();
		}
		Set<String> users = new LinkedHashSet<>();
		users.add(event.path("app_user_id").asString(""));
		if ("TRANSFER".equals(type)) {
			event.path("transferred_from").valueStream().forEach(user -> users.add(user.asString("")));
			event.path("transferred_to").valueStream().forEach(user -> users.add(user.asString("")));
		}
		long grace = event.path("grace_period_expiration_at_ms").asLong(0);
		SubscriptionService.StoreEvent storeEvent = new SubscriptionService.StoreEvent(type,
				event.path("cancel_reason").asString(""), (grace > 0) ? Instant.ofEpochMilli(grace) : null);
		return Flux.fromIterable(users)
			.filter(user -> {
				boolean valid = StringUtils.hasText(user) && !user.startsWith(ANONYMOUS);
				if (!valid) {
					log.info("RevenueCat webhook user skipped: id={}, user={}", id, user);
				}
				return valid;
			})
			.concatMap(user -> {
				log.info("RevenueCat webhook refreshing user: id={}, type={}, userId={}", id, type, user);
				return this.subscriptions.refreshRevenueCat(user, storeEvent);
			})
			.then();
	}

	/** Constant-time comparison; an unset value refuses everything. */
	private boolean authorized(String authorization) {
		String expected = this.properties.webhookAuth();
		if (!StringUtils.hasText(expected) || authorization == null) {
			return false;
		}
		return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), authorization.getBytes(StandardCharsets.UTF_8));
	}

	/**
	 * Hourly: runs again the stored RevenueCat events whose processing failed in the last 3 days; on
	 * success sets {@code processedAt} and clears the error (emails are sent only by a processing
	 * run that gets that far), on failure keeps the new error.
	 */
	public Mono<Void> retryFailed() {
		Query failed = Query.query(Criteria.where("source").is(Subscription.Source.REVENUECAT).and("error").ne(null)
			.and("processedAt").isNull().and("receivedAt").gte(this.clock.instant().minus(Duration.ofDays(3))));
		return this.mongo.find(failed, BillingEvent.class).concatMap(this::retry).then();
	}

	/** Processes a stored event again; never fails (the result is saved on the event). */
	public Mono<Void> retry(BillingEvent stored) {
		Query byId = Query.query(Criteria.where("_id").is(stored.id()));
		log.info("RevenueCat webhook retrying failed event: id={}, type={}", stored.id(), stored.type());
		return process(stored.id(), stored.type(), parse(stored.payload().getBytes(StandardCharsets.UTF_8)).path("event"))
			.then(this.mongo.updateFirst(byId, new Update().set("processedAt", this.clock.instant()).unset("error"), BillingEvent.class))
			.onErrorResume(error -> {
				log.error("RevenueCat event {} ({}) failed again: {}", stored.id(), stored.type(), error.getMessage(), error);
				return this.mongo.updateFirst(byId, new Update().set("error", describe(error)), BillingEvent.class);
			})
			.then();
	}

	private JsonNode parse(byte[] body) {
		try {
			return this.json.readTree(body);
		}
		catch (RuntimeException ex) {
			return MissingNode.getInstance();
		}
	}

	/** What went wrong, without request data: the class, plus our own detail for API errors. */
	private static String describe(Throwable error) {
		String detail = (error instanceof ApiException) ? error.getMessage() : null;
		return error.getClass().getSimpleName() + ((detail == null) ? "" : ": " + detail);
	}

}
