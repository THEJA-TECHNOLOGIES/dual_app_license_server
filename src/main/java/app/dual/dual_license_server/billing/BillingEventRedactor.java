package app.dual.dual_license_server.billing;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import lombok.RequiredArgsConstructor;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import app.dual.dual_license_server.user.User;

/**
 * Removes a deleted user's email, phone, name and UPI id (often a phone number) from the stored
 * webhook payloads. Everything processing reads (ids, amounts, status, dates) stays, so a redacted
 * event can still be retried.
 */
@Service
@RequiredArgsConstructor
public class BillingEventRedactor {

	static final String REDACTED = "[redacted]";

	/** Provider fields that hold personal data, RevenueCat's {@code $email} style attributes included. */
	private static final Pattern PERSONAL = Pattern.compile(
			".*(email|phone).*|(.*_)?contact|(.*_)?vpa|(\\$|(first|last|full|display|customer|holder|card|billing|shipping)_?)?name|\\$displayname",
			Pattern.CASE_INSENSITIVE);

	private final ReactiveMongoTemplate mongo;

	private final JsonMapper json;

	private final Clock clock;

	/**
	 * Redacts the events that name the user or one of their own subscriptions or payments: all of
	 * them the first time, then those received since the last run ({@code User.redactedAt}).
	 */
	public Mono<Void> redact(User user) {
		// No event of the user is older than the account; receivedAt is indexed.
		Instant since = (user.redactedAt() != null) ? user.redactedAt() : user.createdAt();
		Query own = Query.query(Criteria.where("ownerType").is(Subscription.OwnerType.USER).and("ownerId").is(user.id()));
		return this.mongo.find(own, Subscription.class).mapNotNull(Subscription::externalId).collectList()
			.zipWith(this.mongo.find(own, Payment.class).mapNotNull(Payment::razorpayPaymentId).collectList())
			.map(ids -> Stream.of(List.of(user.id()), ids.getT1(), ids.getT2())
				.flatMap(List::stream)
				.map(Pattern::quote)
				.collect(Collectors.joining("|")))
			.flatMapMany(ids -> this.mongo.find(Query.query(Criteria.where("receivedAt").gte(since).and("payload").regex(ids)
				.and("redactedAt").isNull()), BillingEvent.class))
			.concatMap(event -> this.mongo.updateFirst(Query.query(Criteria.where("_id").is(event.id())),
					new Update().set("payload", redact(event.payload())).set("redactedAt", this.clock.instant()), BillingEvent.class))
			.then();
	}

	private String redact(String payload) {
		try {
			JsonNode root = this.json.readTree(payload);
			redact(root);
			return this.json.writeValueAsString(root);
		}
		catch (RuntimeException ex) {
			// Not JSON, so it could never be processed either.
			return REDACTED;
		}
	}

	private static void redact(JsonNode node) {
		if (node instanceof ObjectNode object) {
			for (String field : List.copyOf(object.propertyNames())) {
				JsonNode value = object.get(field);
				if (!PERSONAL.matcher(field).matches()) {
					redact(value);
				}
				else if (!value.isNull() && !value.isBoolean()) {
					object.put(field, REDACTED);
				}
			}
		}
		else if (node instanceof ArrayNode array) {
			array.forEach(BillingEventRedactor::redact);
		}
	}

}
