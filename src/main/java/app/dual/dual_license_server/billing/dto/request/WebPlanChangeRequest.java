package app.dual.dual_license_server.billing.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;

@Schema(name = "WebPlanChange", description = "The paid Personal plan to buy or change to.")
public record WebPlanChangeRequest(@Schema(example = "personal_plus") @NotBlank String planCode) {
}
