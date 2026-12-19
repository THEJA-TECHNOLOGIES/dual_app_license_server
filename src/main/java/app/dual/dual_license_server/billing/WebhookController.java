package app.dual.dual_license_server.billing;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.common.OpenApiConfig;
import app.dual.dual_license_server.common.ProblemDoc;

/** Razorpay webhooks (no token; signed with the webhook secret). */
@RestController
@RequiredArgsConstructor
@Tag(name = "Billing")
public class WebhookController {

	private final WebhookService webhooks;

	@Operation(summary = "Razorpay webhook", description = "Checks `X-Razorpay-Signature` (HMAC-SHA256 of the raw body with the webhook secret), stores the event by `X-Razorpay-Event-Id` (a repeat does nothing) and applies it. 200 after a valid signature, even if applying it failed (kept for replay).")
	@ApiResponse(responseCode = "200", description = "Received.", content = @Content)
	@ApiResponse(responseCode = "400", description = "`/problems/invalid-payment-signature`.", content = @Content(mediaType = OpenApiConfig.PROBLEM_JSON, schema = @Schema(implementation = ProblemDoc.class)))
	@PostMapping("/v1/webhooks/razorpay")
	Mono<Void> razorpayWebhook(@RequestHeader(name = "X-Razorpay-Signature", required = false) String signature,
			@RequestHeader(name = "X-Razorpay-Event-Id", required = false) String eventId, @RequestBody byte[] body) {
		return this.webhooks.razorpay(signature, eventId, body);
	}

}
