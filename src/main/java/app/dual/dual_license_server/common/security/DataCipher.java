package app.dual.dual_license_server.common.security;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * AES-256-GCM for personal identifiers stored in MongoDB. A value is stored as {@code v1:} +
 * base64(iv + ciphertext + tag) with a random 12-byte IV, so the key can be rotated later under a
 * new prefix. Key: {@code app.data-key} (base64 of 32 bytes); required under {@code prod} (see
 * {@code RequiredProductionSettings}), random with a warning elsewhere. Never logs plain text.
 */
@Slf4j
@Component
public class DataCipher {

	private static final String PREFIX = "v1:";

	private static final String TRANSFORMATION = "AES/GCM/NoPadding";

	private static final int IV_BYTES = 12;

	private static final int TAG_BITS = 128;

	private static final int KEY_BYTES = 32;

	private final SecureRandom random = new SecureRandom();

	private final SecretKey key;

	/** HMAC key for {@link #hmac}, derived from the data key so the two are never the same bytes. */
	private final SecretKey hmacKey;

	public DataCipher(@Value("${app.data-key:}") String base64Key) {
		byte[] bytes;
		if (StringUtils.hasText(base64Key)) {
			try {
				bytes = Base64.getDecoder().decode(base64Key.trim());
			}
			catch (IllegalArgumentException ex) {
				throw new IllegalStateException("app.data-key (APP_DATA_KEY) is not valid base64");
			}
			if (bytes.length != KEY_BYTES) {
				throw new IllegalStateException("app.data-key (APP_DATA_KEY) must be base64 of 32 bytes, got " + bytes.length);
			}
		}
		else {
			log.warn("app.data-key (APP_DATA_KEY) is not set: using a random key; encrypted data will be unreadable after restart");
			bytes = new byte[KEY_BYTES];
			this.random.nextBytes(bytes);
		}
		this.key = new SecretKeySpec(bytes, "AES");
		this.hmacKey = new SecretKeySpec(mac(new SecretKeySpec(bytes, "HmacSHA256"), "dual:identifier-hash:v1"), "HmacSHA256");
	}

	/**
	 * HMAC-SHA256 (base64url) of {@code value} with a key derived from the data key: equal values
	 * give equal results, so duplicates are found without decrypting. Null stays null.
	 */
	public String hmac(String value) {
		return (value == null) ? null : Base64.getUrlEncoder().withoutPadding().encodeToString(mac(this.hmacKey, value));
	}

	private static byte[] mac(SecretKey key, String value) {
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(key);
			return mac.doFinal(value.getBytes(StandardCharsets.UTF_8));
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException("HmacSHA256 is always available", ex);
		}
	}

	/** Encrypts {@code plain}; null stays null. */
	public String encrypt(String plain) {
		if (plain == null) {
			return null;
		}
		byte[] iv = new byte[IV_BYTES];
		this.random.nextBytes(iv);
		try {
			Cipher cipher = Cipher.getInstance(TRANSFORMATION);
			cipher.init(Cipher.ENCRYPT_MODE, this.key, new GCMParameterSpec(TAG_BITS, iv));
			byte[] sealed = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
			byte[] out = ByteBuffer.allocate(iv.length + sealed.length).put(iv).put(sealed).array();
			return PREFIX + Base64.getEncoder().encodeToString(out);
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException("Encryption failed", ex);
		}
	}

	/** Decrypts a value made by {@link #encrypt}; null stays null. */
	public String decrypt(String stored) {
		if (stored == null) {
			return null;
		}
		if (!stored.startsWith(PREFIX)) {
			throw new IllegalStateException("Unknown encrypted value version");
		}
		byte[] in = Base64.getDecoder().decode(stored.substring(PREFIX.length()));
		try {
			Cipher cipher = Cipher.getInstance(TRANSFORMATION);
			cipher.init(Cipher.DECRYPT_MODE, this.key, new GCMParameterSpec(TAG_BITS, in, 0, IV_BYTES));
			return new String(cipher.doFinal(in, IV_BYTES, in.length - IV_BYTES), StandardCharsets.UTF_8);
		}
		catch (GeneralSecurityException ex) {
			// No details: the message must not carry data.
			throw new IllegalStateException("Decryption failed");
		}
	}

}
