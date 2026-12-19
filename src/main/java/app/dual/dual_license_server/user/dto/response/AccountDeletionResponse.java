package app.dual.dual_license_server.user.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "The account is deleted, but an App Store or Google Play subscription still renews; only the user can cancel it in the store.")
public record AccountDeletionResponse(@Schema(example = "true") boolean storeSubscriptionActive) {
}
