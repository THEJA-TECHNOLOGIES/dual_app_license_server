package app.dual.dual_license_server.billing.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(name = "VerifyPayment", description = "What Razorpay Checkout returned after the first payment.")
public record VerifyPaymentRequest(@Schema(example = "pay_29QQoUBi66xm2f") @NotBlank @Size(max = 64) String razorpayPaymentId,
		@Schema(example = "sub_00000000000001") @NotBlank @Size(max = 64) String razorpaySubscriptionId,
		@NotBlank @Size(max = 128) String razorpaySignature) {

	@Override
	public String toString() {
		return "VerifyPaymentRequest[razorpaySubscriptionId=" + this.razorpaySubscriptionId + "]";
	}

}
