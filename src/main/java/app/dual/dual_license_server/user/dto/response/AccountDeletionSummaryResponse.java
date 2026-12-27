package app.dual.dual_license_server.user.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

import app.dual.dual_license_server.billing.BillingPeriod;

@Schema(description = "The account about to be deleted.")
public record AccountDeletionSummaryResponse(@Schema(example = "asha@example.com") String email,
		@Schema(example = "personal_plus") String planCode,
		@Schema(description = "The plan's display name; null when no plan matches.", example = "Plus", nullable = true) String planName,
		@Schema(description = "Null without a subscription, or when it has no period.", nullable = true) BillingPeriod period,
		@Schema(description = "Where the plan comes from; null on Free and for a Business member (the Business pays).", nullable = true) BillingSource billingSource,
		@Schema(description = "Personal linked accounts; a Business's stay with it and aren't counted.", example = "3") long linkedAccounts,
		@Schema(description = "Signed-in app devices.", example = "2") long devices) {

	public enum BillingSource {
		RAZORPAY, APP_STORE, PLAY_STORE, COMPLIMENTARY
	}

}
