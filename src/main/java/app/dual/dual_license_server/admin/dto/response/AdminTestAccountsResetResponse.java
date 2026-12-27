package app.dual.dual_license_server.admin.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;

@Builder
@Schema(description = "How much a test-account reset deleted.")
public record AdminTestAccountsResetResponse(@Schema(description = "Test users deleted.") long users,
		@Schema(description = "Businesses owned by a test address, deleted with everything in them.") long businesses,
		@Schema(description = "Test staff deleted (never the caller).") long staff,
		@Schema(description = "Memberships removed, in deleted and in other Businesses.") long members,
		@Schema(description = "Invites removed, in deleted Businesses and to test addresses.") long invites,
		long devices, long licenses, @Schema(description = "Refresh tokens deleted.") long refreshTokens,
		@Schema(description = "Personal ones, those of deleted Businesses and those test users added elsewhere.") long linkedAccounts,
		@Schema(description = "Subscriptions cancelled at Razorpay.") long subscriptionsCancelled,
		@Schema(description = "Razorpay refused or could not be reached: check these in the Razorpay dashboard (ids are in the log).") long subscriptionCancelsFailed,
		@Schema(description = "Stored subscriptions deleted.") long subscriptions, long payments, long refunds, long billingEvents) {
}
