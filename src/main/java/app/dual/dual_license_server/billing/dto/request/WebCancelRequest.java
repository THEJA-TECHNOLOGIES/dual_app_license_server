package app.dual.dual_license_server.billing.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

@Schema(name = "WebCancel", description = "`refund`: true when the page showed a refund (`canCancelWithRefund`), so the user always gets what they confirmed.")
public record WebCancelRequest(@NotNull Boolean refund) {
}
