package app.dual.dual_license_server.common.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.util.Base64;

import org.junit.jupiter.api.Test;

class DataCipherTests {

	static final String KEY = Base64.getEncoder().encodeToString(new byte[32]);

	@Test
	void roundTripWithVersionPrefixAndRandomIv() {
		DataCipher cipher = new DataCipher(KEY);
		String a = cipher.encrypt("+919876543210");
		String b = cipher.encrypt("+919876543210");
		assertThat(a).startsWith("v1:").doesNotContain("9876543210").isNotEqualTo(b);
		// 12-byte IV + 13 bytes of text + 16-byte tag
		assertThat(Base64.getDecoder().decode(a.substring(3))).hasSize(12 + 13 + 16);
		assertThat(cipher.decrypt(a)).isEqualTo("+919876543210");
		assertThat(cipher.encrypt(null)).isNull();
		assertThat(cipher.decrypt(null)).isNull();
	}

	@Test
	void anotherKeyCannotDecrypt() {
		String stored = new DataCipher(KEY).encrypt("asha");
		DataCipher other = new DataCipher(Base64.getEncoder().encodeToString(new byte[] { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11,
				12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32 }));
		assertThatIllegalStateException().isThrownBy(() -> other.decrypt(stored)).withMessageNotContaining("asha");
	}

	@Test
	void wrongSizeKeyIsRefused() {
		assertThatIllegalStateException().isThrownBy(() -> new DataCipher(Base64.getEncoder().encodeToString(new byte[16])))
			.withMessageContaining("32 bytes");
	}

	@Test
	void missingKeyOutsideProdGetsARandomOne() {
		DataCipher cipher = new DataCipher("");
		assertThat(cipher.decrypt(cipher.encrypt("x"))).isEqualTo("x");
	}

}
