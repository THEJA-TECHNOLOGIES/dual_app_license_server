package app.dual.dual_license_server.billing.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(name = "RefundRequest", description = "The payment (`id` in Business billing) and why it should be refunded.")
public record RefundRequestRequest(@NotBlank @Size(max = 64) String paymentId,
		@Schema(example = "Bought 10 seats by mistake, needed 5") @NotBlank @Size(min = 10, max = 500) String reason) {
}
