package app.dual.dual_license_server.billing.dto.response;

import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = "SeatChange", description = "What a seat change did.")
public record SeatChangeResponse(
		@Schema(description = "APPLIED: the seats changed now. SCHEDULED: they change at `scheduledAt`. APPROVAL_NEEDED: nothing changed yet; open Razorpay Checkout with `checkout`, then call verify.") Result result,
		@Schema(description = "The seats the Business has now.", example = "5") int seats,
		@Schema(description = "SCHEDULED only: the seats from `scheduledAt`.", example = "3", nullable = true) Integer scheduledSeats,
		@Schema(description = "SCHEDULED only: the end of the paid period.", nullable = true) Instant scheduledAt,
		@Schema(description = "APPROVAL_NEEDED only: `amount` is charged on approval (0 when nothing is due now); `quantity` is the new seat count.", nullable = true) CheckoutResponse checkout) {

	public enum Result {
		APPLIED, SCHEDULED, APPROVAL_NEEDED
	}

}
