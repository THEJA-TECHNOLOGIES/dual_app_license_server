package app.dual.dual_license_server.billing;

import java.util.List;
import java.util.concurrent.TimeoutException;

import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;

import app.dual.dual_license_server.common.exception.ApiException;
import app.dual.dual_license_server.common.exception.ErrorCode;

/**
 * RevenueCat API v2 over a non-blocking {@code WebClient} ({@code Authorization: Bearer} secret
 * key). Any failure becomes 502 {@code /problems/payment-provider-error}; only status codes are
 * logged.
 */
@Slf4j
@Component
public class RevenueCatClient {

	private final WebClient web;

	private final RevenueCatProperties properties;

	public RevenueCatClient(RevenueCatProperties properties) {
		this.properties = properties;
		this.web = WebClient.builder()
			.baseUrl(properties.baseUrl())
			.defaultHeaders(headers -> {
				if (properties.secretKey() != null && !properties.secretKey().isBlank()) {
					headers.setBearerAuth(properties.secretKey());
				}
			})
			.build();
	}

	/**
	 * {@code GET /v2/projects/{project_id}/customers/{customer_id}/subscriptions} (first page of
	 * 100; production only unless sandbox is allowed). An unknown customer (404) has none.
	 */
	public Mono<List<JsonNode>> subscriptions(String customerId) {
		log.info("RevenueCat GET subscriptions: customerId={}, projectId={}, allowSandbox={}", customerId,
				this.properties.projectId(), this.properties.allowSandbox());
		return this.web.get()
			.uri(uri -> {
				uri.path("/v2/projects/{project}/customers/{customer}/subscriptions").queryParam("limit", 100);
				if (!this.properties.allowSandbox()) {
					uri.queryParam("environment", "production");
				}
				return uri.build(this.properties.projectId(), customerId);
			})
			.retrieve()
			.onStatus(HttpStatusCode::isError, response -> response.createException().map(error -> (Throwable) error))
			.bodyToMono(JsonNode.class)
			.timeout(this.properties.responseTimeout())
			.map(found -> {
				List<JsonNode> items = found.path("items").valueStream().toList();
				log.info("RevenueCat GET subscriptions response: customerId={}, itemCount={}", customerId, items.size());
				return items;
			})
			.onErrorResume(WebClientResponseException.class, error -> {
				if (error.getStatusCode().value() == HttpStatus.NOT_FOUND.value()) {
					log.info("RevenueCat customer not found (404): customerId={}", customerId);
					return Mono.just(List.of());
				}
				log.warn("RevenueCat refused request: customerId={}, status={}, body={}", customerId,
						error.getStatusCode().value(), error.getResponseBodyAsString());
				return Mono.error(new ApiException(ErrorCode.PAYMENT_PROVIDER_ERROR, "The store billing service refused the request."));
			})
			.onErrorMap(error -> error instanceof WebClientRequestException || error instanceof TimeoutException, error -> {
				log.warn("RevenueCat unreachable: customerId={}, error={}", customerId, error.getMessage());
				return new ApiException(ErrorCode.PAYMENT_PROVIDER_ERROR, "The store billing service could not be reached.");
			});
	}

}
