package app.dual.dual_license_server.billing;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.MissingNode;

import app.dual.dual_license_server.common.Hashes;
import app.dual.dual_license_server.common.exception.ApiException;
import app.dual.dual_license_server.common.exception.ErrorCode;

/**
 * {@code POST /v1/webhooks/razorpay}: the signature is checked on the raw bytes before anything
 * is parsed (400 when wrong); the event is stored by its id (a repeat does nothing), then
 * processed, recording {@code processedAt} or the error. After a valid signature the answer is
 * always 200, so Razorpay doesn't retry our own failures forever.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WebhookService {

	private final RazorpayProperties properties;

	private final ReactiveMongoTemplate mongo;

	private final SubscriptionService subscriptions;

	private final RefundService refunds;

	private final JsonMapper json;

	private final Clock clock;

	public Mono<Void> razorpay(String signature, String eventId, byte[] body) {
		if (!Signatures.valid(this.properties.webhookSecret(), body, signature)) {
			return Mono.error(new ApiException(ErrorCode.INVALID_PAYMENT_SIGNATURE));
		}
		JsonNode event = parse(body);
		String id = StringUtils.hasText(eventId) ? eventId : "sha256:" + Hashes.sha256(new String(body, StandardCharsets.UTF_8));
		String type = event.path("event").asString("");
		BillingEvent stored = new BillingEvent(id, Subscription.Source.RAZORPAY, type, new String(body, StandardCharsets.UTF_8),
				this.clock.instant(), null, null, null);
		Query byId = Query.query(Criteria.where("_id").is(id));
		return this.mongo.insert(stored)
			.flatMap(_ -> process(type, event)
				.then(this.mongo.updateFirst(byId, new Update().set("processedAt", this.clock.instant()), BillingEvent.class))
				.onErrorResume(error -> {
					log.warn("Razorpay event {} ({}) failed: {}", id, type, error.getClass().getSimpleName());
					return this.mongo.updateFirst(byId, new Update().set("error", describe(error)), BillingEvent.class);
				}))
			.then()
			.onErrorResume(DuplicateKeyException.class, _ -> Mono.empty());
	}

	/**
	 * Hourly: runs again the stored Razorpay events whose processing failed in the last 3 days; on
	 * success sets {@code processedAt} and clears the error (emails are sent only by a processing
	 * run that gets that far), on failure keeps the new error.
	 */
	public Mono<Void> retryFailed() {
		Query failed = Query.query(Criteria.where("source").is(Subscription.Source.RAZORPAY).and("error").ne(null)
			.and("processedAt").isNull().and("receivedAt").gte(this.clock.instant().minus(Duration.ofDays(3))));
		return this.mongo.find(failed, BillingEvent.class).concatMap(this::retry).then();
	}

	/** Processes a stored event again; never fails (the result is saved on the event). */
	public Mono<Void> retry(BillingEvent stored) {
		Query byId = Query.query(Criteria.where("_id").is(stored.id()));
		return process(stored.type(), parse(stored.payload().getBytes(StandardCharsets.UTF_8)))
			.then(this.mongo.updateFirst(byId, new Update().set("processedAt", this.clock.instant()).unset("error"), BillingEvent.class))
			.onErrorResume(error -> {
				log.warn("Razorpay event {} ({}) failed again: {}", stored.id(), stored.type(), error.getClass().getSimpleName());
				return this.mongo.updateFirst(byId, new Update().set("error", describe(error)), BillingEvent.class);
			})
			.then();
	}

	private Mono<Void> process(String type, JsonNode event) {
		return type.startsWith("refund.") ? this.refunds.handleEvent(type, event) : this.subscriptions.handleEvent(type, event);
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
		String detail = (error instanceof ApiException api || error instanceof IllegalStateException) ? error.getMessage() : null;
		return error.getClass().getSimpleName() + ((detail == null) ? "" : ": " + detail);
	}

}
