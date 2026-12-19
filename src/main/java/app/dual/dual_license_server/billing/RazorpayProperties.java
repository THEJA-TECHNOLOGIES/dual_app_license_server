package app.dual.dual_license_server.billing;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code app.razorpay.*}: the key id (not secret; also returned to Checkout), the key secret and
 * the webhook secret (environment only, required under {@code prod} and {@code test}), and the API
 * base URL. The secrets never appear in {@link #toString()}.
 */
@ConfigurationProperties("app.razorpay")
public record RazorpayProperties(String keyId, String keySecret, String webhookSecret,
		@DefaultValue("https://api.razorpay.com") String baseUrl) {

	@Override
	public String toString() {
		return "RazorpayProperties[keyId=" + this.keyId + ", baseUrl=" + this.baseUrl + "]";
	}

}
