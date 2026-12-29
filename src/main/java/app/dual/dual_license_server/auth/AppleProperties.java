package app.dual.dual_license_server.auth;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.StringUtils;

/**
 * {@code app.apple.*}: the Sign in with Apple key that lets us revoke a user's Apple tokens when
 * their account is deleted. Off, with no calls to Apple, unless all three values are set.
 * {@code privateKey} is the text of the .p8 file; it comes only from the environment and never
 * appears in {@link #toString()}.
 */
@ConfigurationProperties("app.apple")
public record AppleProperties(String teamId, String keyId, String privateKey,
		@DefaultValue("https://appleid.apple.com") String baseUrl, @DefaultValue("5s") Duration responseTimeout) {

	public boolean enabled() {
		return StringUtils.hasText(this.teamId) && StringUtils.hasText(this.keyId) && StringUtils.hasText(this.privateKey);
	}

	@Override
	public String toString() {
		return "AppleProperties[enabled=" + enabled() + ", baseUrl=" + this.baseUrl + "]";
	}

}
