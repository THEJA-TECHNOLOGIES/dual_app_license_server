package app.dual.dual_license_server.admin.dto.response;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

import app.dual.dual_license_server.user.Identity;

@Schema(description = "A user with their sign-in providers (never the provider's subject), Business membership, store subscription and complimentary subscription.")
public record AdminUserDetailResponse(AdminUserResponse user, List<Identity.Provider> identities,
		@Schema(nullable = true) AdminMembershipResponse membership,
		@Schema(nullable = true, description = "App Store or Google Play subscription, read-only.") AdminStoreSubscriptionResponse revenuecat,
		@Schema(nullable = true, description = "Active complimentary subscription granted by Theja Admin.") AdminComplimentarySubscriptionResponse complimentarySubscription) {
}
