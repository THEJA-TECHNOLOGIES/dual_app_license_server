package app.dual.dual_license_server.admin;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Instant;

import org.junit.jupiter.api.Test;

import app.dual.dual_license_server.common.security.Totp;

/** RFC 6238 vectors (SHA1, last 6 digits) and identifier masking; no Spring, no database. */
class TotpTests {

	static final String RFC_SECRET = Totp.base32("12345678901234567890".getBytes(StandardCharsets.US_ASCII));

	@Test
	void matchesTheRfcTestVectors() {
		assertThat(Totp.code(RFC_SECRET, Totp.step(Instant.ofEpochSecond(59)))).isEqualTo("287082");
		assertThat(Totp.code(RFC_SECRET, Totp.step(Instant.ofEpochSecond(1111111109)))).isEqualTo("081804");
		assertThat(Totp.code(RFC_SECRET, Totp.step(Instant.ofEpochSecond(2000000000)))).isEqualTo("279037");
	}

	@Test
	void acceptsOneStepEitherSideAndNeverAnOldStep() {
		Instant now = Instant.ofEpochSecond(1111111109);
		long step = Totp.step(now);
		assertThat(Totp.matchingStep(RFC_SECRET, Totp.code(RFC_SECRET, step - 1), now, 0)).isEqualTo(step - 1);
		assertThat(Totp.matchingStep(RFC_SECRET, Totp.code(RFC_SECRET, step + 1), now, 0)).isEqualTo(step + 1);
		assertThat(Totp.matchingStep(RFC_SECRET, Totp.code(RFC_SECRET, step + 2), now, 0)).isEqualTo(-1);
		assertThat(Totp.matchingStep(RFC_SECRET, Totp.code(RFC_SECRET, step), now, step)).isEqualTo(-1);
		assertThat(Totp.matchingStep(RFC_SECRET, "12a456", now, 0)).isEqualTo(-1);
	}

	@Test
	void base32RoundTrips() {
		String secret = Totp.newSecret();
		assertThat(secret).hasSize(32).matches("[A-Z2-7]+");
		assertThat(Totp.base32(Totp.unbase32(secret))).isEqualTo(secret);
	}

	@Test
	void masksPhonesAndOtherIdentifiers() {
		assertThat(IdentifierMask.mask("+919876543118")).isEqualTo("+91 ••••• ••118");
		assertThat(IdentifierMask.mask("+14155550123")).startsWith("+1 ").endsWith("123");
		assertThat(IdentifierMask.mask("support")).isEqualTo("su•••••");
		assertThat(IdentifierMask.mask("ab")).isEqualTo("••");
		assertThat(IdentifierMask.mask(null)).isNull();
	}

}
