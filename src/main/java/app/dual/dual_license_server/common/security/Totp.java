package app.dual.dual_license_server.common.security;

import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * RFC 6238 TOTP as authenticator apps use it: HMAC-SHA1, 6 digits, 30-second steps, secrets as
 * Base32 (RFC 4648, no padding). Checks accept the current step and one either side.
 */
public final class Totp {

	public static final long PERIOD_SECONDS = 30;

	private static final String BASE32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";

	private static final SecureRandom RANDOM = new SecureRandom();

	private Totp() {
	}

	/** A new 160-bit secret, Base32. */
	public static String newSecret() {
		byte[] bytes = new byte[20];
		RANDOM.nextBytes(bytes);
		return base32(bytes);
	}

	public static long step(Instant at) {
		return Math.floorDiv(at.getEpochSecond(), PERIOD_SECONDS);
	}

	/**
	 * The step {@code code} matches (current or one either side) if it is later than
	 * {@code lastStep}; otherwise -1.
	 */
	public static long matchingStep(String secret, String code, Instant now, long lastStep) {
		if (code == null || !code.matches("\\d{6}")) {
			return -1;
		}
		long current = step(now);
		for (long s = current - 1; s <= current + 1; s++) {
			if (s > lastStep && MessageDigest.isEqual(code(secret, s).getBytes(StandardCharsets.US_ASCII),
					code.getBytes(StandardCharsets.US_ASCII))) {
				return s;
			}
		}
		return -1;
	}

	/** The 6-digit code for {@code step}. */
	public static String code(String secret, long step) {
		try {
			Mac mac = Mac.getInstance("HmacSHA1");
			mac.init(new SecretKeySpec(unbase32(secret), "HmacSHA1"));
			byte[] hash = mac.doFinal(ByteBuffer.allocate(8).putLong(step).array());
			int offset = hash[hash.length - 1] & 0x0f;
			int binary = ((hash[offset] & 0x7f) << 24) | ((hash[offset + 1] & 0xff) << 16) | ((hash[offset + 2] & 0xff) << 8)
					| (hash[offset + 3] & 0xff);
			return String.format("%06d", binary % 1_000_000);
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException("HmacSHA1 is always available", ex);
		}
	}

	/** {@code otpauth://totp/Theja%20Admin:email?secret=...&issuer=Theja%20Admin} for the QR code. */
	public static String otpauthUri(String email, String secret) {
		return otpauthUri("Theja Admin", email, secret);
	}

	/** {@code otpauth://totp/<issuer>:email?secret=...&issuer=<issuer>} for the QR code. */
	public static String otpauthUri(String issuerName, String email, String secret) {
		String issuer = URLEncoder.encode(issuerName, StandardCharsets.UTF_8).replace("+", "%20");
		return "otpauth://totp/" + issuer + ":" + URLEncoder.encode(email, StandardCharsets.UTF_8) + "?secret=" + secret
				+ "&issuer=" + issuer + "&algorithm=SHA1&digits=6&period=" + PERIOD_SECONDS;
	}

	public static String base32(byte[] bytes) {
		StringBuilder out = new StringBuilder();
		int buffer = 0;
		int bits = 0;
		for (byte b : bytes) {
			buffer = (buffer << 8) | (b & 0xff);
			bits += 8;
			while (bits >= 5) {
				out.append(BASE32.charAt((buffer >> (bits - 5)) & 31));
				bits -= 5;
			}
		}
		if (bits > 0) {
			out.append(BASE32.charAt((buffer << (5 - bits)) & 31));
		}
		return out.toString();
	}

	public static byte[] unbase32(String text) {
		ByteBuffer out = ByteBuffer.allocate(text.length() * 5 / 8);
		int buffer = 0;
		int bits = 0;
		for (char c : text.toUpperCase(java.util.Locale.ROOT).toCharArray()) {
			int value = BASE32.indexOf(c);
			if (value < 0) {
				throw new IllegalArgumentException("Not Base32");
			}
			buffer = (buffer << 5) | value;
			bits += 5;
			if (bits >= 8) {
				out.put((byte) (buffer >> (bits - 8)));
				bits -= 8;
			}
		}
		return out.array();
	}

}
