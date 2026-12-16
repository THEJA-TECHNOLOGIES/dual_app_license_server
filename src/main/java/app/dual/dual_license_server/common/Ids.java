package app.dual.dual_license_server.common;

import java.security.SecureRandom;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * UUIDv7 ids (RFC 9562) as lower-case strings: a 48-bit Unix-millisecond timestamp
 * followed by random bits, so ids sort by creation time as strings and as UUIDs.
 * <p>
 * Within one millisecond the 12-bit {@code rand_a} field is a counter, so ids made by this
 * process are strictly increasing; if the counter overflows, the timestamp is moved ahead by
 * one millisecond (RFC 9562, section 6.2, method 3). Lock-free, no I/O.
 */
public final class Ids {

	private static final SecureRandom RANDOM = new SecureRandom();

	/** Last issued value of {@code (unixMillis << 12) | counter}. */
	private static final AtomicLong LAST = new AtomicLong();

	private Ids() {
	}

	public static String newId() {
		return newUuid().toString();
	}

	static UUID newUuid() {
		long now = System.currentTimeMillis() << 12;
		long stamp = LAST.updateAndGet(last -> Math.max(now, last + 1));
		long millis = stamp >>> 12;
		long counter = stamp & 0xFFF;

		long msb = (millis << 16) | (0x7L << 12) | counter;
		long lsb = (RANDOM.nextLong() & 0x3FFF_FFFF_FFFF_FFFFL) | 0x8000_0000_0000_0000L;
		return new UUID(msb, lsb);
	}

}
