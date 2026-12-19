package app.dual.dual_license_server.billing.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = "CheckoutStart", description = "Values for Razorpay Checkout. Amount in minor units for the whole quantity.")
public record CheckoutResponse(@Schema(example = "sub_00000000000001") String subscriptionId,
		@Schema(example = "rzp_test_XXXXXXXXXXXXXX") String keyId, @Schema(example = "5000") long amount,
		@Schema(example = "INR") String currency, @Schema(example = "Plus") String planName, @Schema(example = "1") int quantity) {
}
