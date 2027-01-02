package app.dual.dual_license_server.billing.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = "WebPlanChangeStarted", description = "Nothing changes before the user pays or, for a lower plan, approves the new amount.")
public record WebPlanChangeResponse(
		@Schema(description = "Opens Razorpay Checkout on the website itself; send its answer to `/payment`. Amount 0 for a lower plan.") CheckoutResponse checkout,
		@Schema(nullable = true, description = "Razorpay's own page for the same payment, which does not return to the website.", example = "https://rzp.io/i/abc") String checkoutUrl) {
}
