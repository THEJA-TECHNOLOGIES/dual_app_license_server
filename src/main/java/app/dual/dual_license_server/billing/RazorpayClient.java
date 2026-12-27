package app.dual.dual_license_server.billing;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.TimeoutException;

import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;

import app.dual.dual_license_server.common.exception.ApiException;
import app.dual.dual_license_server.common.exception.ErrorCode;

/**
 * The Razorpay API over a non-blocking {@code WebClient} with basic auth (key id and secret).
 * Any refusal becomes 502 {@code /problems/payment-provider-error} carrying Razorpay's own
 * description; secrets are never logged.
 */
@Slf4j
@Component
public class RazorpayClient {

	private static final int PAGE = 100;

	private final WebClient web;

	private final Duration responseTimeout;

	public RazorpayClient(RazorpayProperties properties) {
		this.responseTimeout = properties.responseTimeout();
		this.web = WebClient.builder()
			.baseUrl(properties.baseUrl())
			.defaultHeaders(headers -> {
				if (properties.keyId() != null && properties.keySecret() != null) {
					headers.setBasicAuth(properties.keyId(), properties.keySecret());
				}
			})
			.build();
	}

	/** {@code POST /v1/plans}: period {@code monthly} or {@code yearly}, interval 1. */
	public Mono<JsonNode> createPlan(String period, String name, long amount, String currency, String description,
			Map<String, String> notes) {
		log.info("Razorpay POST /v1/plans: name={}, period={}, currency={}, amount={}", name, period, currency, amount);
		Map<String, Object> body = Map.of("period", period, "interval", 1, "item",
				Map.of("name", name, "amount", amount, "currency", currency, "description", description), "notes", notes);
		return call(this.web.post().uri("/v1/plans").bodyValue(body));
	}

	public Mono<JsonNode> fetchPlan(String planId) {
		return call(this.web.get().uri("/v1/plans/{id}", planId));
	}

	/** Every plan of the account, page by page. */
	public Flux<JsonNode> listPlans() {
		return page(0).expand(found -> (found.path("items").size() < PAGE) ? Mono.empty()
				: page(found.path("skip").asInt()))
			.concatMapIterable(found -> found.path("items").valueStream().toList());
	}

	private Mono<JsonNode> page(int skip) {
		return call(this.web.get().uri(uri -> uri.path("/v1/plans").queryParam("count", PAGE).queryParam("skip", skip).build()))
			.map(found -> ((tools.jackson.databind.node.ObjectNode) found).put("skip", skip + PAGE));
	}

	public Mono<JsonNode> createSubscription(Map<String, Object> body) {
		return call(this.web.post().uri("/v1/subscriptions").bodyValue(body));
	}

	public Mono<JsonNode> fetchSubscription(String subscriptionId) {
		return call(this.web.get().uri("/v1/subscriptions/{id}", subscriptionId));
	}

	/** {@code PATCH /v1/subscriptions/{id}}: {@code plan_id}, {@code quantity}, {@code schedule_change_at}. */
	public Mono<JsonNode> updateSubscription(String subscriptionId, Map<String, Object> body) {
		return call(this.web.patch().uri("/v1/subscriptions/{id}", subscriptionId).bodyValue(body));
	}

	/** Cancels now, or at the end of the current cycle. */
	public Mono<JsonNode> cancelSubscription(String subscriptionId, boolean atCycleEnd) {
		return call(this.web.post().uri("/v1/subscriptions/{id}/cancel", subscriptionId)
			.bodyValue(Map.of("cancel_at_cycle_end", atCycleEnd ? 1 : 0)));
	}

	/** Drops an update scheduled for the end of the cycle. */
	public Mono<JsonNode> cancelScheduledChanges(String subscriptionId) {
		return call(this.web.post().uri("/v1/subscriptions/{id}/cancel_scheduled_changes", subscriptionId));
	}

	public Mono<JsonNode> fetchPayment(String paymentId) {
		return call(this.web.get().uri("/v1/payments/{id}", paymentId));
	}

	/** The invoices of a subscription ({@code payment_id} once paid). */
	public Flux<JsonNode> subscriptionInvoices(String subscriptionId) {
		return call(this.web.get().uri(uri -> uri.path("/v1/invoices").queryParam("subscription_id", subscriptionId).build()))
			.flatMapIterable(found -> found.path("items").valueStream().toList());
	}

	/** {@code GET /v1/invoices/{id}}: the invoice of a subscription charge ({@code short_url} is its page). */
	public Mono<JsonNode> fetchInvoice(String invoiceId) {
		return call(this.web.get().uri("/v1/invoices/{id}", invoiceId));
	}

	/** {@code POST /v1/payments/{id}/refund}: {@code amount} in minor units. */
	public Mono<JsonNode> refundPayment(String paymentId, long amount, Map<String, String> notes) {
		return call(this.web.post().uri("/v1/payments/{id}/refund", paymentId).bodyValue(Map.of("amount", amount, "notes", notes)));
	}

	private Mono<JsonNode> call(WebClient.RequestHeadersSpec<?> request) {
		return request.retrieve()
			.onStatus(HttpStatusCode::isError, RazorpayClient::refusal)
			.bodyToMono(JsonNode.class)
			.timeout(this.responseTimeout)
			.onErrorMap(error -> error instanceof WebClientRequestException || error instanceof TimeoutException, error -> {
				log.warn("Razorpay unreachable: {}", error.getClass().getSimpleName());
				return new ApiException(ErrorCode.PAYMENT_PROVIDER_ERROR, "The payment provider could not be reached.");
			});
	}

	private static Mono<Throwable> refusal(ClientResponse response) {
		return response.bodyToMono(JsonNode.class)
			.map(body -> body.path("error").path("description").asString(""))
			.defaultIfEmpty("")
			.map(description -> {
				log.warn("Razorpay refused request: status={}, description={}", response.statusCode().value(), description);
				return new ApiException(ErrorCode.PAYMENT_PROVIDER_ERROR,
						description.isBlank() ? "The payment provider refused the request." : description);
			});
	}

}
