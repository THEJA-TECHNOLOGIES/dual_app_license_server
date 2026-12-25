package app.dual.dual_license_server.admin.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

import app.dual.dual_license_server.billing.Subscription;

@Schema(description = "Who pays: a Personal user, or a Business with its Owner's email. Name and email are null once deleted.")
public record BillingOwnerResponse(@Schema(nullable = true) Subscription.OwnerType type, @Schema(nullable = true) String id,
		@Schema(nullable = true) String name, @Schema(nullable = true) String email) {

	@Override
	public String toString() {
		return "BillingOwnerResponse[type=" + this.type + ", id=" + this.id + "]";
	}

}
